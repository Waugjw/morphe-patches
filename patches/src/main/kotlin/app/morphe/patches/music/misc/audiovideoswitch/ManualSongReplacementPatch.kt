package app.morphe.patches.music.misc.audiovideoswitch

import app.morphe.patcher.patch.patch
import app.morphe.patches.music.misc.settings.PreferenceScreen
import app.morphe.patches.music.shared.Constants.COMPATIBILITY_YOUTUBE_MUSIC
import app.morphe.patches.shared.misc.settings.preference.NonInteractivePreference

val manualSongReplacementPatch = patch(
    name = "Manual song replacement",
    description = "Replaces a selected local queue entry with a YouTube or YouTube Music link.",
    default = false,
) {
    dependsOn(enableAudioVideoSwitchPatch)
    compatibleWith(COMPATIBILITY_YOUTUBE_MUSIC)
    execute {
        PreferenceScreen.PLAYER.addPreferences(
            NonInteractivePreference(
                key = "morphe_music_replace_song",
                titleKey = null,
                summaryKey = null,
                tag = "app.morphe.extension.music.patches.ReplaceSongPreference",
                selectable = true,
            ),
        )
    }
}
