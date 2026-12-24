/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.misc.songreplacement

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.Patcher
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.getReference
import app.morphe.patches.music.interaction.jam.QueueItemImplementationFingerprint
import app.morphe.patches.music.video.mode.AudioVideoToggleFingerprint
import app.morphe.patches.music.interaction.playlisttracktap.CommandResolverFingerprint
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import kotlin.test.assertTrue
import app.morphe.patcher.PatcherConfig
import app.morphe.patcher.dex.SdkDexVerifier
import app.morphe.patches.music.interaction.crossfade.crossfadePatch
import app.morphe.patches.music.interaction.jam.jamQueueSharingPatch
import app.morphe.patches.music.misc.assistant.settingsAssistantPatch
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assumptions.assumeTrue
import java.io.File
import java.nio.file.Files
import kotlin.test.Test

class ManualSongReplacementApkTest {
    @Test
    fun `replacement with Jam and Crossfade produces verifiable dex`() {
        val path = System.getProperty("songReplacementApk")
        assumeTrue(!path.isNullOrBlank(), "Pass -PsongReplacementApk=/path/to/music.apk")
        val sdk = File(requireNotNull(System.getenv("ANDROID_HOME")))
        val workspace = Files.createTempDirectory("song-replacement").toFile()
        try {
            Patcher(PatcherConfig(File(path), workspace, verifier = SdkDexVerifier(sdk))).use { patcher ->
                // The Music extension references hosts supplied by the default Settings assistant patch.
                val fixture = patch {
                    dependsOn(manualSongReplacementPatch, jamQueueSharingPatch, crossfadePatch, settingsAssistantPatch)
                    execute {
                        val resolver = CommandResolverFingerprint.method
                        val calls = resolver.instructions.mapNotNull { it.getReference<MethodReference>()?.name }
                        assertTrue(calls.indexOf("overrideCommand") in 0 until calls.indexOf("execute"),
                            "Resolve a playlist tap before scheduling native playback")
                        val command = mutableClassDefBy(resolver.parameterTypes.first().toString())
                        val copy = command.methods.single { it.name == "patch_copyPlaylistTrackCommand" }
                        val builders = copy.instructions.mapNotNull { it.getReference<MethodReference>()?.name }
                        assertTrue("toBuilder" in builders && "createBuilder" !in builders,
                            "Retain the original playlist command and its other extensions")
                        val items = QueueItemImplementationFingerprint.matchAll()
                            .map { it.originalClassDef.type }.distinct().map { mutableClassDefBy(it) }
                            .filter { item -> item.methods.any { it.name == "patch_prepareQueuePayload" } }
                        assertTrue(items.size >= 2, "Both plain and wrapped rows must prepare replacements")
                        for (item in items) {
                            val prepared = item.methods.filter {
                                it.instructions.firstOrNull()?.getReference<MethodReference>()?.name == "patch_prepareQueuePayload"
                            }
                            assertTrue(prepared.any { it.name == "<init>" }, "Prepare before constructor use")
                            assertTrue(prepared.any { it.name != "<init>" }, "Prepare before metadata update")
                        }
                        val constructors = AudioVideoToggleFingerprint.classDef.methods.filter { it.name == "<init>" }
                        assertTrue(constructors.isNotEmpty() && constructors.all { constructor ->
                            constructor.instructions.any { it.getReference<MethodReference>()?.name == "captureMode" }
                        }, "Capture the dispatcher before the first tap")

                        // Guard the stock decisions. This cannot establish live server behavior.
                        for (anchor in listOf(
                            "saveQueueSnapshot", "restoreLocalQueue", "fetchServerQueueWithTimeout",
                            "isLocalQueueNewerThanServerQueue", "should_record_offline_playback_last_position_%s",
                            "offline/offline_video_playback_position_sync", "handleOfflineVideoPlaybackPositionUpdate"
                        )) {
                            val matches = Fingerprint(strings = listOf(anchor)).matchAll()
                            assertTrue(matches.isNotEmpty(), anchor)
                            for (match in matches) {
                                assertTrue(match.method.instructions.none {
                                    it.getReference<MethodReference>()?.definingClass?.startsWith("Lapp/morphe/") == true
                                }, "Unexpected interception of $anchor")
                            }
                        }
                    }
                }
                patcher += setOf(fixture)
                runBlocking {
                    patcher().collect { result ->
                        result.exception?.let { throw AssertionError("${result.patch}", it) }
                    }
                }
                patcher.get()
            }
        } finally {
            workspace.deleteRecursively()
        }
    }
}
