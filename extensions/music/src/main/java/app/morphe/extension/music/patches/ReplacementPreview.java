package app.morphe.extension.music.patches;

import static app.morphe.extension.shared.StringRef.str;

import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.SystemClock;

import java.lang.ref.WeakReference;
import java.util.List;
import java.util.function.Consumer;

import app.morphe.extension.music.patches.album.AlbumRequests;
import app.morphe.extension.music.shared.VideoInformation;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

/** Uses the player's existing time events while a user preview is pending. */
public final class ReplacementPreview {
    private static volatile WeakReference<MediaSession> session = new WeakReference<>(null);
    private static volatile Preview pending;

    private static final class Preview {
        final PlaylistTagsProto.Entry entry;
        final String target;
        final long revision;
        final WeakReference<Consumer<Boolean>> completion;
        MediaSession previous;
        long position;
        long sampledAt;
        boolean resolving;

        Preview(PlaylistTagsProto.Entry entry, String target, long revision, Consumer<Boolean> completion) {
            this.entry = entry;
            this.target = target;
            this.revision = revision;
            this.completion = new WeakReference<>(completion);
        }

        boolean valid() {
            return PlaylistReplacement.enabled() && revision == PlaylistReplacement.editRevision.get();
        }
    }

    /** Active from before launching B through the final metadata save, never a player-ID guess. */
    static boolean verifying() {
        Preview preview = pending;
        return preview != null && preview.valid();
    }

    static void cancel() {
        Preview preview = pending;
        pending = null;
        if (preview != null) complete(preview, false);
    }

    private static void complete(Preview preview, boolean success) {
        var callback = preview.completion.get();
        if (callback != null) Utils.runOnMainThread(() -> callback.accept(success));
    }

    public static void metadata(MediaSession source, MediaMetadata data) {
        if (session.get() != source) session = new WeakReference<>(source);
    }

    static boolean progressed(long before, long after, long elapsed) {
        return before >= 0 && elapsed > 0 && elapsed <= 3500 && after > before
                && after - before <= 2 * elapsed + 500;
    }

    static void start(PlaylistTagsProto.Entry entry, String target, long revision, Consumer<Boolean> completion) {
        Preview preview = new Preview(entry, target, revision, completion);
        pending = preview;
        Utils.runOnMainThreadDelayed(() -> {
            if (pending != preview) return;
            pending = null;
            Logger.printInfo(() -> "Manual replacement save: target=" + preview.target + " result=timeout");
            if (preview.valid()) Utils.showToastShort(str("morphe_music_replace_song_unavailable"));
            complete(preview, false);
        }, 60_000);
    }

    public static void onTime(long position) {
        Preview preview = pending;
        if (preview == null) return;
        Utils.runOnMainThread(() -> sample(preview, position));
    }

    private static void sample(Preview preview, long position) {
        if (pending != preview || preview.resolving) return;
        if (!preview.valid()) {
            pending = null;
            complete(preview, false);
            return;
        }
        MediaSession current = session.get();
        MediaController controller = current == null ? null : current.getController();
        var info = controller == null ? null : controller.getPlaybackInfo();
        var metadata = controller == null ? null : controller.getMetadata();
        var state = controller == null ? null : controller.getPlaybackState();
        if (info == null || info.getPlaybackType() != MediaController.PlaybackInfo.PLAYBACK_TYPE_LOCAL
                || state == null || state.getState() != PlaybackState.STATE_PLAYING || metadata == null
                || !preview.target.equals(metadata.getString(MediaMetadata.METADATA_KEY_MEDIA_ID))
                || !preview.target.equals(VideoInformation.getVideoId())) {
            preview.previous = null;
            return;
        }
        long now = SystemClock.elapsedRealtime();
        boolean playing = preview.previous == current && progressed(preview.position, position, now - preview.sampledAt);
        preview.previous = current;
        preview.position = position;
        preview.sampledAt = now;
        if (!playing) return;

        var track = new PlaylistDisplay.Track(metadata.getString(MediaMetadata.METADATA_KEY_TITLE),
                metadata.getString(MediaMetadata.METADATA_KEY_ARTIST),
                "https://i.ytimg.com/vi/" + preview.target + "/default.jpg",
                metadata.getLong(MediaMetadata.METADATA_KEY_DURATION) / 1000);
        if (!ReplacementMetadata.valid(track)) return;
        preview.resolving = true;
        Utils.runOnBackgroundThread(() -> {
            byte[] renderer = null;
            try {
                renderer = AlbumRequests.getSongs(List.of(preview.target), 12_000).get(preview.target);
            } catch (RuntimeException ex) {
                Logger.printDebug(() -> "Could not fetch the manual replacement renderer", ex);
            }
            byte[] result = renderer;
            var display = NativePlaylistReplacement.withNativeArtwork(track, result);
            Utils.runOnMainThread(() -> {
                if (pending != preview) return;
                if (!preview.valid()) { pending = null; complete(preview, false); return; }
                boolean saved = PlaylistReplacement.mappings.put(preview.entry, preview.target, display, result);
                pending = null;
                Logger.printInfo(() -> "Manual replacement save: source=" + preview.entry.video()
                        + " target=" + preview.target + " result=" + saved);
                if (saved) PlaylistReplacement.queueChanged();
                complete(preview, saved);
                Utils.showToastShort(str(saved ? "morphe_music_replace_song_saved"
                        : "morphe_music_replace_song_unavailable"));
            });
        });
    }
}
