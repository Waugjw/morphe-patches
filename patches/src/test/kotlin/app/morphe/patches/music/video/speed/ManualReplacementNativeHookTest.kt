package app.morphe.patches.music.video.speed

import app.morphe.patcher.Patcher
import app.morphe.patcher.PatcherConfig
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.classDefForEach
import app.morphe.patcher.patch.packageMetadata
import app.morphe.patcher.patch.mutableClassDefBy
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.reference.StringReference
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

class ManualReplacementNativeHookTest {
    @Test
    fun `official Music targets remain available`() {
        assertTrue(app.morphe.patches.music.shared.Constants.COMPATIBILITY_YOUTUBE_MUSIC.targets.any {
            it.version == "9.49.53"
        })
    }

    @Test
    fun `native replacement bridges preserve queue and menu identity`() {
        val apk = System.getProperty("jamApk")
        assumeTrue(!apk.isNullOrBlank()) { "Pass -PjamApk for the native menu register regression" }
        var playbackStart: ClassDef? = null
        var requirePlayback = false
        val check = patch {
            dependsOn(downloadsPatch, smartDownloadsPatch, manualSongReplacementPatch)
            execute {
                if (packageMetadata.versionName != "9.49.51") {
                    requirePlayback = packageMetadata.versionName == "9.50.51"
                    val bridges = mutableMapOf<String, Int>()
                    classDefForEach { cls ->
                        if (cls.methods.any { method -> method.implementation?.instructions?.any {
                            it.getReference<StringReference>()?.string?.startsWith("PlaybackStartDescriptor:") == true
                        } == true }) playbackStart = mutableClassDefBy(cls)
                        for (method in cls.methods) {
                            if (method.implementation != null && method.name.startsWith("patch_")) {
                                bridges[method.name] = (bridges[method.name] ?: 0) + 1
                            }
                        }
                    }
                    assertEquals(2, bridges["patch_prepareQueuePayload"])
                    assertEquals(2, bridges["patch_playlistPayload"])
                    assertEquals(1, bridges["patch_prepareShelfBatch"])
                    assertTrue((bridges["patch_nativePlaylistMenu"] ?: 0) > 0)
                    assertEquals(1, bridges["patch_queueSnapshot"])
                    var eligibilityHooks = 0
                    classDefForEach { cls ->
                        cls.methods.forEach { method ->
                            if (method.implementation?.instructions?.firstOrNull()
                                    ?.getReference<MethodReference>()?.name == "beforeEligibility") {
                                eligibilityHooks++
                                assertEquals("Z", method.returnType)
                                assertEquals(1, method.parameterTypes.size)
                                assertTrue(AccessFlags.STATIC.isSet(method.accessFlags))
                            }
                        }
                    }
                    assertEquals(1, eligibilityHooks)
                    var openers = 0
                    classDefForEach { cls ->
                        cls.methods.filter { it.name == "patch_nativePlaylistMenu" }.forEach { helper ->
                            openers++
                            assertTrue(helper.implementation!!.instructions.none { it.opcode == Opcode.INSTANCE_OF },
                                "Native row eligibility must use its own menu and live playlist, not one renderer class")
                        }
                    }
                    assertTrue(openers > 0)
                    return@execute
                }
                // Native 9.49.51 origin bridges must identify page + original list item,
                // not the current player or last menu.
                assertTrue(classDefBy("Lgko;").interfaces.contains(
                    "Lapp/morphe/extension/music/patches/PlaylistMenuContext\$Page;"))
                // 9.49.51 has plain and counterpart queue items. Both must expose
                // their ORIGINAL native payload to occurrence-aware replacement.
                for ((type, payload) in listOf("Lhyk;" to "Lapju;", "Lhym;" to "Lapkb;")) {
                    val item = classDefBy(type)
                    assertTrue(item.interfaces.contains(
                        "Lapp/morphe/extension/music/patches/PlaylistReplacement\$Row;"))
                    val getter = item.methods.single { it.name == "patch_playlistPayload" }
                    val read = getter.implementation!!.instructions.first()
                        .getReference<com.android.tools.smali.dexlib2.iface.reference.FieldReference>()!!
                    assertEquals(type, read.definingClass)
                    assertEquals("a", read.name)
                    assertEquals(payload, read.type)
                    val ctor = item.methods.single { it.name == "<init>" }
                    assertEquals("patch_prepareQueuePayload", ctor.implementation!!.instructions.first()
                        .getReference<MethodReference>()?.name)
                    val prepareCall = ctor.implementation!!.instructions.first() as RegisterRangeInstruction
                    assertEquals(1, prepareCall.registerCount)
                    assertEquals(ctor.implementation!!.registerCount - 2, prepareCall.startRegister,
                        "Only the payload parameter may change; preserve native UID and constructor flags")
                    assertTrue(item.methods.any { it.name == "patch_setPlaylistPayload" })
                    assertTrue(classDefBy(payload).interfaces.contains(
                        "Lapp/morphe/extension/music/patches/QueueOrigin\$Payload;"))
                }
                for ((type, methods) in listOf("Lhyk;" to listOf("<init>", "u"), "Lhym;" to listOf("z", "w"))) {
                    val item = classDefBy(type)
                    assertTrue(item.interfaces.contains(
                        "Lapp/morphe/extension/music/patches/ReplacementQueueDisplay\$Item;"))
                    for (name in methods) assertTrue(item.methods.single { it.name == name }
                        .implementation!!.instructions.any { instruction ->
                            instruction.getReference<MethodReference>()?.let {
                                it.definingClass.endsWith("/ReplacementQueueDisplay;") && it.name == "prepare"
                            } == true
                        }, "$type->$name must prepare metadata before any holder is bound")
                }
                assertTrue(classDefBy("Ljhf;").methods.flatMap {
                    it.implementation?.instructions?.toList().orEmpty()
                }.any { it.getReference<MethodReference>()?.let { ref ->
                    ref.definingClass.endsWith("/ReplacementQueueDisplay;") && ref.name == "display"
                } == true })
                val queueSnapshot = classDefBy("Labri;").methods.single { it.name == "patch_queueSnapshot" }
                val snapshotCode = queueSnapshot.implementation!!.instructions.toList()
                assertTrue(snapshotCode.any { it.opcode == Opcode.MONITOR_ENTER })
                assertTrue(snapshotCode.none { it.getReference<MethodReference>()?.let { ref ->
                    ref.name == "subList" || ref.definingClass == "Labrm;"
                } == true }, "Patch snapshots must not acquire the observable lane monitor")
                assertTrue(snapshotCode.any { it.getReference<MethodReference>()?.let { ref ->
                    ref.definingClass == "Labre;" && ref.name == "O"
                } == true })
                assertTrue(classDefBy("Liby;").methods.single { it.name == "patch_atvItems" }
                    .implementation!!.instructions.any {
                        it.getReference<MethodReference>()?.name == "patch_queueSnapshot"
                    })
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
                assertTrue(show.none { it.getReference<MethodReference>()?.name == "patch_manualReplacementItems" })
                for (type in listOf("Ljgi;", "Ljgj;")) {
                    assertTrue(classDefBy(type).methods.none { it.name == "patch_preparePlaylistRow" },
                        "Shelf rendering must run on native batches, not on each holder bind")
                }
                val shelfOwner = classDefBy("Like;")
                for (name in listOf("G", "hT")) {
                    val body = shelfOwner.methods.single { it.name == name }.implementation!!.instructions.toList()
                    val convert = body.indexOfFirst { it.getReference<MethodReference>()?.name == "w" }
                    val batch = body.indexOfFirst { it.getReference<MethodReference>()?.name == "patch_prepareShelfBatch" }
                    assertEquals(convert + 2, batch)
                    assertEquals((body[convert + 1] as OneRegisterInstruction).registerA,
                        (body[batch] as FiveRegisterInstruction).registerD)
                }
                assertTrue(shelfOwner.methods.single { it.name == "<init>" }.implementation!!.instructions.any {
                    it.getReference<MethodReference>()?.name == "register"
                }, "Native cached models must be refreshed without holder listeners")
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
                assertEquals(0, header.implementation!!.instructions.count {
                    it.getReference<MethodReference>()?.name == "pageReady"
                })

            }
        }
        Patcher(PatcherConfig(File(apk!!), createTempDirectory("music-menu-registers").toFile())).use { patcher ->
            patcher += setOf(check)
            runBlocking {
                patcher().collect { result ->
                    assertEquals(null, result.exception, result.exception?.stackTraceToString())
                }
            }
            if (requirePlayback) assertTrue(playbackStart != null, "Native playback descriptor must resolve")
            playbackStart?.let { cls ->
                val helper = cls.methods.single { it.name == "patch_manualPlayback" }
                val body = helper.implementation!!.instructions.toList()
                val constructors = body.mapNotNull { it.getReference<MethodReference>() }
                    .filter { it.name == "<init>" }
                val contextCtor = constructors.single { it.definingClass != cls.type }
                assertEquals(List(5) { "Lj$/util/Optional;" }, contextCtor.parameterTypes.map { it.toString() },
                    "The synthetic no-argument context constructor throws null on 9.50.51")
                val nativeCtor = constructors.single { it.definingClass == cls.type }
                val mediaTypes = setOf(nativeCtor.parameterTypes[0].toString(), nativeCtor.parameterTypes[2].toString())
                for (field in cls.fields.filter { !AccessFlags.STATIC.isSet(it.accessFlags) &&
                        !AccessFlags.FINAL.isSet(it.accessFlags) && it.type !in mediaTypes }) {
                    assertTrue(body.any { it.opcode in listOf(Opcode.IPUT, Opcode.IPUT_OBJECT, Opcode.IPUT_BOOLEAN) &&
                        it.getReference<com.android.tools.smali.dexlib2.iface.reference.FieldReference>()?.toString() == field.toString() },
                        "Native request state must survive: $field")
                }
                assertTrue(cls.methods.single { it.name == "patch_manualWatchCommand" }
                    .implementation!!.instructions.any { it.opcode == Opcode.IF_NEZ },
                    "The embedded watch command is nullable")
            }
        }
    }
}
