package app.morphe.patches.music.video.speed

import app.morphe.patcher.Patcher
import app.morphe.patcher.PatcherConfig
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.getReference
import app.morphe.patches.music.interaction.downloads.MusicMenuBottomSheetItemsFingerprint
import app.morphe.patches.music.interaction.downloads.downloadsPatch
import app.morphe.patches.music.interaction.downloads.smartDownloadsPatch
import app.morphe.patches.music.misc.audiovideoswitch.manualSongReplacementPatch
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assumptions.assumeTrue
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PlaybackSpeedMenuHookTest {
    @Test
    fun `menu hooks preserve the list producer after parameter cloning`() {
        val apk = System.getProperty("jamApk")
        assumeTrue(!apk.isNullOrBlank()) { "Pass -PjamApk for the native menu register regression" }
        val check = patch {
            dependsOn(downloadsPatch, smartDownloadsPatch, manualSongReplacementPatch, playbackSpeedPatch)
            execute {
                MusicMenuBottomSheetItemsFingerprint.clearMatch()
                RenderedPlayerMenuFingerprint.clearMatch()
                val menus = listOfNotNull(MusicMenuBottomSheetItemsFingerprint.match(),
                    RenderedPlayerMenuFingerprint.matchOrNull())
                assertEquals(2, menus.size, "Both menu renderers must be covered on 9.49.51")
                for (match in menus) {
                    val instructions = match.method.implementation!!.instructions.toList()
                    val iterator = match.instructionMatches.first {
                        it.instruction.getReference<MethodReference>()?.name == "iterator"
                    }
                    val speed = instructions.indexOfFirst {
                        it.getReference<MethodReference>()?.name == "positionPlaybackSpeedItem"
                    }
                    assertTrue(speed > 0 && speed < iterator.index)
                    val call = instructions[speed] as RegisterRangeInstruction
                    val result = instructions[speed + 1] as OneRegisterInstruction
                    assertEquals(call.startRegister, result.registerA)
                    // Manual replacement returns a List immediately before the speed hook.
                    // The stale cached index placed it before the renderer's List field read.
                    val producer = instructions[speed - 1]
                    assertEquals(Opcode.MOVE_RESULT_OBJECT, producer.opcode)
                    assertEquals(call.startRegister, (producer as OneRegisterInstruction).registerA)
                    val helper = instructions[speed - 2].getReference<MethodReference>()!!
                    assertEquals("patch_manualReplacementItems", helper.name)
                    assertTrue(AccessFlags.PUBLIC.isSet(classDefBy(helper.definingClass).methods
                        .single { it.name == helper.name }.accessFlags),
                        "The modern renderer must be allowed to call the shared helper")
                    assertTrue(instructions.take(speed).any {
                        it.opcode == Opcode.IGET_OBJECT && it is TwoRegisterInstruction
                            && it.registerA == call.startRegister && it.registerB == call.startRegister
                    }, "The renderer must produce the list before either menu hook")
                    assertTrue(instructions.drop(speed + 2).take(iterator.index - speed - 2)
                        .none { it.opcode == Opcode.IGET_OBJECT })
                }
            }
        }
        Patcher(PatcherConfig(File(apk!!), createTempDirectory("music-menu-registers").toFile())).use { patcher ->
            patcher += setOf(check)
            runBlocking {
                patcher().collect { result ->
                    assertEquals(null, result.exception, result.exception?.stackTraceToString())
                }
            }
        }
    }
}
