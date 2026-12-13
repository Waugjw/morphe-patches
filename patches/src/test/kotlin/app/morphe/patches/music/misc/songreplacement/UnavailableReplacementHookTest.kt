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
import app.morphe.patcher.util.getReference
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.Opcode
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
        val testPatch = patch {
            dependsOn(manualSongReplacementPatch)
            execute {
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
                assertTrue(eligibility!!.implementation!!.instructions.first().getReference<MethodReference>()!!
                    .definingClass.endsWith("/QueueOrigin;"))
                val code = service!!.implementation!!.instructions.toList()
                assertEquals("prepare", code.first().getReference<MethodReference>()!!.name)
                assertTrue(code.first().getReference<MethodReference>()!!.definingClass.endsWith("/ReplacementPlayback;"))
                val media = start!!.methods.single { it.name == "patch_manualPlayback" }.implementation!!.instructions.toList()
                val context = media.mapNotNull { it.getReference<MethodReference>() }.single {
                    it.name == "<init>" && it.definingClass != start!!.type
                }
                assertEquals(List(5) { "Lj$/util/Optional;" }, context.parameterTypes.map { it.toString() })
                assertTrue(start!!.methods.single { it.name == "patch_manualWatchCommand" }.implementation!!.instructions.any {
                    it.opcode == Opcode.IF_NEZ
                })
            }
        }
    }
}
