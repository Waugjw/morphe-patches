package app.morphe.patches.music.misc.audiovideoswitch

import app.morphe.patches.music.misc.mediasession.addSetMetadataWithSessionHook
import app.morphe.patches.music.misc.mediasession.addSetPlaybackStateHook
import app.morphe.patches.music.misc.mediasession.mediaSessionHookPatch
import app.morphe.patcher.patch.patch
import app.morphe.util.ResourceGroup
import app.morphe.util.copyResources
import app.morphe.patches.music.misc.settings.PreferenceScreen
import app.morphe.patches.music.shared.Constants.COMPATIBILITY_YOUTUBE_MUSIC
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.music.misc.proto.elementProtoParserHookPatch
import app.morphe.patches.shared.misc.proto.hookElement
import app.morphe.patches.shared.misc.settings.preference.NonInteractivePreference
import app.morphe.patches.music.interaction.playlisttracktap.playlistTrackTapPatch
import app.morphe.patches.music.interaction.jam.concreteImplementationsOf
import app.morphe.patches.music.interaction.jam.queueItemConstructorFingerprint
import app.morphe.patcher.patch.classDefBy
import com.android.tools.smali.dexlib2.AccessFlags
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patches.music.layout.playlisttags.MenuBottomSheetItemsFingerprint
import app.morphe.patches.music.layout.playlisttags.MenuBottomSheetOnStartFingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.util.findFreeRegister
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction

val manualSongReplacementPatch = patch(
    name = "Manual song replacement",
    description = "Replaces a selected local queue entry with a YouTube or YouTube Music link.",
    default = false,
) {
    dependsOn(
        mediaSessionHookPatch, enableAudioVideoSwitchPatch, playlistTrackTapPatch, elementProtoParserHookPatch,
        patch {
            execute {
                copyResources("manualsongreplacement", ResourceGroup("drawable", "morphe_replace_song_swap.xml"))
            }
        },
    )
    compatibleWith(COMPATIBILITY_YOUTUBE_MUSIC)
    execute {
        val preview = "Lapp/morphe/extension/music/patches/ReplacementPreview;"
        addSetMetadataWithSessionHook("$preview->metadata(Landroid/media/session/MediaSession;Landroid/media/MediaMetadata;)V")
        addSetPlaybackStateHook("$preview->state(Landroid/media/session/PlaybackState;)V")
        hookElement("Lapp/morphe/extension/music/patches/PlaylistDisplay;->element")
        PreferenceScreen.PLAYER.addPreferences(
            SwitchPreference("morphe_music_manual_replacement"),
            NonInteractivePreference("morphe_music_clear_replacements", titleKey = null, summaryKey = null,
                tag = "app.morphe.extension.music.patches.ClearPlaylistMappingsPreference", selectable = true),
        )
        // Jam may have wrapped enqueue by this point. P3 only needs the native row message.
        val queue = audioVideoQueueAbi
        val implementations = concreteImplementationsOf(queue.itemType)
        val constructor = queueItemConstructorFingerprint(
            implementations.map { it.type }.toSet(),
            classDefBy(queue.managerType).fields.map { it.type }.toSet(),
        ).originalMethod
        val proto = constructor.parameterTypes[1].toString()
        val payloads = implementations.mapNotNull { impl ->
            val field = impl.fields.singleOrNull { it.type == proto && !AccessFlags.STATIC.isSet(it.accessFlags) }
            field?.let { impl.type to it }
        }
        require(payloads.any { (type, _) -> type == constructor.definingClass }) {
            "Missing or ambiguous native playlist payload on ${constructor.definingClass}"
        }
        payloads.forEach { (type, field) ->
            mutableClassDefBy(type).addPatchInterface(
                "Lapp/morphe/extension/music/patches/PlaylistReplacement\$Row;",
                "patch_playlistPayload",
                "iget-object v0, p0, $field\nreturn-object v0",
            )
        }
        val field = MenuBottomSheetItemsFingerprint.instructionMatches.first().fieldReference
        MenuBottomSheetOnStartFingerprint.let { fingerprint ->
            fingerprint.method.apply {
                val index = fingerprint.instructionMatches.first().index
                val dialog = getInstruction<TwoRegisterInstruction>(index).registerA
                val menu = findFreeRegister(index + 1, dialog)
                addInstructions(index + 1, """
                    iget-object v$menu, p0, $field
                    invoke-static {v$dialog, v$menu}, Lapp/morphe/extension/music/patches/PlaylistReplacement;->menu(Landroid/app/Dialog;Ljava/lang/Object;)V
                """)
            }
        }
    }
}
