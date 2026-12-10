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
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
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
                // Native 9.49.51 origin bridges must identify page + original list item,
                // not the current player or last menu.
                assertTrue(classDefBy("Lgko;").interfaces.contains(
                    "Lapp/morphe/extension/music/patches/PlaylistMenuContext\$Page;"))
                val rowClass = classDefBy("Ladgz;")
                assertTrue(AccessFlags.FINAL.isSet(rowClass.fields.single { it.name == "a" }.accessFlags))
                assertTrue(!AccessFlags.FINAL.isSet(rowClass.fields.single { it.type == "[B" }.accessFlags))
                val rowBridge = rowClass.methods.single { it.name == "patch_playlistOriginalBytes" }
                assertTrue(rowBridge.implementation!!.instructions.any {
                    it.getReference<MethodReference>()?.name == "patch_parseNewElement"
                }, "The original native bytes must bypass replacement hooks")
                assertTrue(classDefBy("Landroid/support/v7/widget/RecyclerView;").methods.any {
                    it.name == "patch_refreshPlaylistRows"
                })
                assertTrue(classDefBy("Lizz;").methods.single { it.name == "k" }
                    .implementation!!.instructions.any {
                        it.getReference<MethodReference>()?.name == "patch_nativePlaylistMenu"
                    }, "Direct native overflow must report its actual sender and row")
                val opener = classDefBy("Lizz;")
                val bridge = opener.methods.single { it.name == "patch_nativePlaylistMenu" }.implementation!!
                val bridgeCode = bridge.instructions.toList()
                val parse = bridgeCode.indexOfFirst { it.getReference<MethodReference>()?.name == "parseFrom" }
                val scope = bridgeCode.indexOfFirst { it.getReference<MethodReference>()?.name == "nativeShelfMenu" }
                assertTrue(scope >= 0 && parse > scope)
                assertEquals((bridgeCode[scope + 1] as OneRegisterInstruction).registerA,
                    (bridgeCode[parse] as FiveRegisterInstruction).registerD)
                assertEquals(Opcode.RETURN_OBJECT, bridgeCode[parse + 3].opcode)
                assertEquals(Opcode.RETURN_OBJECT, bridgeCode.last().opcode)
                assertEquals(bridge.registerCount - 3, (bridgeCode.last() as OneRegisterInstruction).registerA)
                val open = opener.methods.single { it.name == "k" }.implementation!!.instructions.toList()
                val scoped = (open[1] as OneRegisterInstruction).registerA
                val legacyDispatch = open.single { it.getReference<MethodReference>()?.let { target ->
                    target.definingClass == "Lizz;" && target.name == "j"
                } == true } as FiveRegisterInstruction
                assertEquals(scoped, legacyDispatch.registerD)
                val show = opener.methods.single { it.name == "j" }.implementation!!.instructions.toList()
                val handoff = show.indexOfFirst { it.getReference<MethodReference>()?.name == "patch_manualReplacementItems" }
                assertTrue(handoff >= 2)
                val filtered = (show[handoff - 1] as OneRegisterInstruction).registerA
                val source = (show[handoff - 2] as FiveRegisterInstruction).registerD
                val insert = show[handoff] as FiveRegisterInstruction
                assertEquals(filtered, insert.registerC)
                assertEquals(source, insert.registerD)
                val output = (show[handoff + 1] as OneRegisterInstruction).registerA
                assertEquals(output, (show[handoff + 2] as FiveRegisterInstruction).registerD)
                assertEquals(listOf("Ljava/lang/Iterable;"), show[handoff + 2].getReference<MethodReference>()!!.parameterTypes)
                for (type in listOf("Ljgi;", "Ljgj;")) {
                    val shelf = classDefBy(type)
                    assertTrue(shelf.methods.single { it.name == "d" }.implementation!!.instructions.first()
                        .getReference<MethodReference>()?.name == "patch_preparePlaylistRow")
                    assertTrue(shelf.methods.single { it.name == "patch_rebindPlaylistRow" }.implementation!!.instructions.any {
                        it.getReference<MethodReference>()?.let { ref -> ref.definingClass == type && ref.name == "d" } == true
                    })
                    val prep = shelf.methods.single { it.name == "patch_preparePlaylistRow" }.implementation!!.instructions
                    assertEquals(type == "Ljgj;", prep.any {
                        it.getReference<MethodReference>()?.definingClass == "Likf;"
                    })
                }
                val click = classDefBy("Ljgh;").methods.flatMap { it.implementation?.instructions?.toList().orEmpty() }
                assertTrue(click.count { it.getReference<MethodReference>()?.let { target ->
                    target.definingClass == "Lijh;" && target.name == "d"
                } == true } >= 2)
                assertTrue(classDefBy("Lwij;").methods.none { it.name == "patch_prepareManualReplacementResponse" },
                    "Manual replacement must let native WatchNext load the original playlist")
                val detail = classDefBy("Liiz;")
                assertTrue(detail.interfaces.contains("Lapp/morphe/extension/music/patches/PlaylistMenuContext\$Page;"))
                assertTrue(detail.methods.single { it.name == "onResume" }.implementation!!.instructions.first()
                    .getReference<MethodReference>()?.name == "attachPage")
                val header = detail.methods.single { it.name == "q" && it.parameterTypes.size == 2 }
                assertEquals(2, header.implementation!!.instructions.count {
                    it.getReference<MethodReference>()?.name == "pageReady"
                })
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
