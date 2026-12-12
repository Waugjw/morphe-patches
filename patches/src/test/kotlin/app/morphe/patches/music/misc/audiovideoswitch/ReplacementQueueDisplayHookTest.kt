package app.morphe.patches.music.misc.audiovideoswitch

import app.morphe.patcher.Patcher
import app.morphe.patcher.PatcherConfig
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.getReference
import app.morphe.patcher.util.p0Register
import app.morphe.patches.music.interaction.jam.QueueItemImplementationFingerprint
import app.morphe.patches.music.interaction.jam.QueueRowBindingFingerprint
import app.morphe.patches.music.interaction.jam.jamQueueSharingPatch
import app.morphe.patches.shared.misc.fix.proto.fixProtoLibraryPatch
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assumptions.assumeTrue
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ReplacementQueueDisplayHookTest {
    @Test
    fun `renderer discovery uses the native entry point after Jam renames its implementation`() {
        val path = System.getProperty("crossfadeApks")
        assumeTrue(!path.isNullOrBlank()) { "Pass a single -PcrossfadeApks APK for this native regression" }
        val apk = File(path!!)
        assumeTrue(apk.isFile) { "This regression requires one APK file" }
        val check = patch {
            dependsOn(jamQueueSharingPatch, fixProtoLibraryPatch)
            execute {
                QueueRowBindingFingerprint.clearMatch()
                val bind = QueueRowBindingFingerprint.method
                assertEquals("patch_jamBindRow", bind.name)
                val types = QueueItemImplementationFingerprint.matchAll()
                    .map { it.originalClassDef.type }.distinct()
                assertEquals(2, types.size)
                hookReplacementQueueDisplay(types)
                val renderer = bind.parameterTypes[1].toString()
                for (type in types) {
                    val item = classDefBy(type)
                    assertTrue(item.interfaces.contains(
                        "Lapp/morphe/extension/music/patches/ReplacementQueueDisplay\$Item;"))
                    val read = item.methods.single { it.name == "patch_queueRenderer" }
                        .implementation!!.instructions.first().getReference<FieldReference>()!!
                    assertEquals(type, read.definingClass)
                    assertEquals(renderer, read.type)
                    assertTrue(item.methods.any { method -> method.implementation?.instructions?.any {
                        it.getReference<MethodReference>()?.let { ref ->
                            ref.definingClass.endsWith("/ReplacementQueueDisplay;") && ref.name == "prepare"
                        } == true
                    } == true })
                }
                val calls = bind.implementation!!.instructions.filter {
                    it.getReference<MethodReference>()?.let { ref ->
                        ref.definingClass.endsWith("/ReplacementQueueDisplay;") && ref.name == "display"
                    } == true
                }.toList()
                assertEquals(1, calls.size)
                val display = calls.single() as FiveRegisterInstruction
                assertEquals(bind.p0Register + 3, display.registerC)
                assertEquals(bind.p0Register + 2, display.registerD)
            }
        }
        Patcher(PatcherConfig(apk, createTempDirectory("queue-renderer-regression").toFile(), validate = true)).use { patcher ->
            patcher += setOf(check)
            runBlocking { patcher().collect { result ->
                assertEquals(null, result.exception, result.exception?.stackTraceToString())
            } }
        }
    }
}
