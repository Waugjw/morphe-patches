package app.morphe.patches.music.misc.songreplacement

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.Patcher
import app.morphe.patcher.PatcherConfig
import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.string
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patches.music.interaction.jam.QueueItemImplementationFingerprint
import app.morphe.patches.music.interaction.playlisttracktap.CommandResolverFingerprint
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.packageMetadata
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.util.getReference
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.analysis.*
import com.android.tools.smali.dexlib2.analysis.reflection.ReflectionClassDef
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assumptions.assumeTrue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import java.io.File
import kotlin.io.path.createTempDirectory

class UnavailableReplacementHookTest {
    @Test fun `native media is replaced before coordinator and fetch`() {
        val apk = System.getProperty("jamApk")
        assumeTrue(!apk.isNullOrEmpty())
        var start: ClassDef? = null
        var service: Method? = null
        var eligibility: Method? = null
        var browse: ClassDef? = null
        var model: ClassDef? = null
        val testPatch = patch {
            dependsOn(manualSongReplacementPatch)
            execute {
                val logger=classDefBy("Lapp/morphe/extension/shared/Logger;")
                val append=logger.methods.single { it.name=="appendToLogBuffer" }
                assertTrue(append.implementation!!.instructions.none {
                    it.getReference<MethodReference>()?.let { ref -> ref.definingClass=="Ljava/util/Deque;" && ref.name=="size" }==true
                }, "Logger append must not traverse the whole deque")
                assertEquals(1,logger.fields.count { it.name=="patch_logEntries" })
                for (bind in listOf(PlaylistShelfBindFingerprint.method, WrappedPlaylistShelfBindFingerprint.method)) {
                    val instructions = bind.implementation!!.instructions.toList()
                    val call = instructions.first()
                    assertEquals("bindKnown", call.getReference<MethodReference>()?.name)
                    assertEquals(Opcode.INVOKE_STATIC_RANGE, call.opcode)
                    assertEquals(1, (call as RegisterRangeInstruction).registerCount)
                    val parameter = bind.implementation!!.registerCount - 1
                    assertEquals(parameter, call.startRegister)
                    assertEquals(Opcode.MOVE_RESULT_OBJECT, instructions[1].opcode)
                    assertEquals(parameter, (instructions[1] as OneRegisterInstruction).registerA)
                }
                browse = BrowseFragmentOnCreateFingerprint.classDef
                model = BrowseModelBrowseIdFingerprint.classDef
                assertEquals("Ljava/lang/String;", BrowseModelBrowseIdFingerprint.originalMethod.returnType)
                if (packageMetadata.versionName >= "9.50") {
                    start = Fingerprint(name = "toString", filters = listOf(
                        string("PlaybackStartDescriptor:", StringComparisonType.STARTS_WITH))).classDef
                    val plain = QueueItemImplementationFingerprint.matchAll().map { it.originalClassDef }
                        .distinctBy { it.type }.flatMap { it.methods }.single {
                            it.name == "<init>" && it.parameterTypes.size == 3 &&
                                it.parameterTypes[0] == "J" && it.parameterTypes[2] == "Z"
                        }
                    val payload = plain.parameterTypes[1].toString()
                    val command = CommandResolverFingerprint.originalMethod.parameterTypes.first().toString()
                    eligibility = Fingerprint(parameters = listOf(payload), returnType = "Z", filters = listOf(
                        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = payload, type = command),
                        methodCall(parameters = listOf(command), returnType = "Z")
                    )).method
                    service = Fingerprint(strings = listOf("Playbackservice#startRequest called without PlaybackStartDescriptor")).method

                }
            }
        }
        Patcher(PatcherConfig(File(apk!!), createTempDirectory("replacement-native").toFile())).use { patcher ->
            patcher += setOf(testPatch)
            var count = 0
            runBlocking { patcher().collect { result ->
                assertEquals(null, result.exception, result.exception?.stackTraceToString()); count++
            } }
            assertTrue(count > 0)
            if (patcher.context.packageMetadata.versionName >= "9.50") {
            val bridges = start!!.methods.filter { it.name.startsWith("patch_manual") }
            assertEquals(6, bridges.size, "Playback bridges must be checked after patch finalizers")
            for (bridge in bridges) {
                for (instruction in bridge.implementation!!.instructions) {
                    val called = instruction.getReference<MethodReference>() ?: continue
                    if (called.definingClass.contains('/')) continue
                    var owner: ClassDef? = classDefBy(called.definingClass)
                    var declaration: Method? = null
                    while (owner != null && declaration == null) {
                        declaration = owner.methods.singleOrNull { it.name == called.name &&
                                it.returnType == called.returnType &&
                                        it.parameterTypes.map { type -> type.toString() } == called.parameterTypes.map { type -> type.toString() } }
                        owner = if (declaration == null && owner.superclass != "Ljava/lang/Object;")
                            owner.superclass?.let { classDefBy(it) } else null
                    }
                    assertTrue(declaration != null, "Unresolved playback bridge call: $called")
                    val isStatic = AccessFlags.STATIC.isSet(declaration!!.accessFlags)
                    val opcode = instruction.opcode
                    assertEquals(isStatic, opcode == Opcode.INVOKE_STATIC || opcode == Opcode.INVOKE_STATIC_RANGE,
                        "Wrong invocation kind in $bridge: $opcode targets $called (flags=${declaration.accessFlags})")
                    if (!isStatic && (called.name == "<init>" || AccessFlags.PRIVATE.isSet(declaration.accessFlags))) {
                        assertTrue(opcode == Opcode.INVOKE_DIRECT || opcode == Opcode.INVOKE_DIRECT_RANGE,
                            "Constructor/private method needs direct invocation: $called")
                    }
                    val arguments = called.parameterTypes.sumOf { if (it == "J" || it == "D") 2 else 1 } +
                            if (isStatic) 0 else 1
                    val count = when (instruction) {
                        is FiveRegisterInstruction -> instruction.registerCount
                        is RegisterRangeInstruction -> instruction.registerCount
                        else -> error("Unexpected invoke encoding: $opcode")
                    }
                    assertEquals(arguments, count, "Wrong receiver/argument count: $called")
                }
            }
            }
            val provider = ClassProvider { type ->
                when (type) {
                    browse!!.type -> browse
                    model!!.type -> model
                    else -> try { ReflectionClassDef(Class.forName(type.substring(1, type.length - 1).replace('/', '.'))) }
                        catch (_: ClassNotFoundException) { null }
                }
            }
            val getter = browse!!.methods.single { it.name == "patch_playlistBrowseId" }
            val analyzer = MethodAnalyzer(ClassPath(listOf(provider), false, ClassPath.NOT_ART), getter, null, false)
            assertEquals(null, analyzer.analysisException)
            var returns = 0
            for (instruction in analyzer.analyzedInstructions) {
                if (instruction.instruction.opcode != Opcode.RETURN_OBJECT) continue
                returns++
                val register = (instruction.instruction as OneRegisterInstruction).registerA
                val type = instruction.getPreInstructionRegisterType(register)
                assertTrue(type.category == RegisterType.NULL || type.type?.type == getter.returnType,
                    "Browse ID return must be String or explicit null, not the nullable model: $type")
            }
            assertTrue(returns > 0)
            if (patcher.context.packageMetadata.versionName >= "9.50") {
                assertTrue(eligibility!!.implementation!!.instructions.first().getReference<MethodReference>()!!
                    .definingClass.endsWith("/QueueOrigin;"))
                val code = service!!.implementation!!.instructions.toList()
                assertEquals("prepare", code.first().getReference<MethodReference>()!!.name)
                assertTrue(code.first().getReference<MethodReference>()!!.definingClass.endsWith("/ReplacementPlayback;"))
                val media = start!!.methods.single { it.name == "patch_manualPlayback" }.implementation!!.instructions.toList()
                assertTrue(media.any { it.opcode == Opcode.IPUT_WIDE }, "Preserve native millisecond position")
                val calls = media.mapNotNull { it.getReference<MethodReference>() }
                assertTrue(calls.any { it.definingClass == start!!.type && it.returnType != "V"
                        && it.parameterTypes.isEmpty() }, "Copy native request policy before replacing media data")
                assertTrue(calls.any { it.definingClass != start!!.type && it.returnType == start!!.type
                        && it.parameterTypes.isEmpty() }, "Build through the native descriptor builder")
                assertTrue(start!!.methods.single { it.name == "patch_manualWatchCommand" }.implementation!!.instructions.any {
                    it.opcode == Opcode.IF_NEZ
                })
                // Execute the finalized native descriptor on ART before packaging an MPP.
                com.android.tools.smali.dexlib2.writer.pool.DexPool.writeTo(
                    "build/replacement-playback-probe.dex",
                    com.android.tools.smali.dexlib2.immutable.ImmutableDexFile(
                        com.android.tools.smali.dexlib2.Opcodes.getDefault(), listOf(start!!,
                            Fingerprint(parameters = listOf(start!!.type, "L", "L"), returnType = "V", filters = listOf(
                                methodCall(definingClass = "Lapp/morphe/extension/music/patches/ReplacementPlayback;", name = "queueOrigin")
                            )).classDef,
                            Fingerprint(parameters = listOf(), returnType = "L", filters = listOf(
                                fieldAccess(opcode = Opcode.IGET_OBJECT, type = start!!.type),
                                methodCall(definingClass = "Lapp/morphe/extension/music/patches/ReplacementPlayback;", name = "queueOrigin")
                            )).classDef)))
            }
        }
    }
}
