package app.morphe.extension.music.patches;

import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.SystemClock;
import java.lang.ref.WeakReference;
import app.morphe.extension.music.shared.VideoInformation;
import app.morphe.extension.shared.Utils;
import static app.morphe.extension.shared.StringRef.str;

/** Only a user-initiated preview schedules progress observations. */
public final class ReplacementPreview {
    private static volatile WeakReference<MediaSession> session = new WeakReference<>(null);
    private static volatile long interruptions;

    public static void metadata(MediaSession source, MediaMetadata data) {
        if (session.get() != source) session = new WeakReference<>(source);
    }

    public static void state(PlaybackState state) {
        if (state == null || state.getState() != PlaybackState.STATE_PLAYING) interruptions++;
    }

    static boolean progressed(long before, long after, long elapsed) {
        return before >= 0 && elapsed > 0 && elapsed <= 3500 && after > before
                && after - before <= 2 * elapsed + 500;
    }

    static void start(PlaylistTagsProto.Entry entry, String target, long revision) {
        long deadline = SystemClock.elapsedRealtime() + 60_000;
        Utils.runOnMainThreadDelayed(new Runnable() {
            MediaSession previous;
            long position, sampledAt, epoch;
            public void run() {
                if (!PlaylistReplacement.enabled() || revision != PlaylistReplacement.editRevision.get()) return;
                long now = SystemClock.elapsedRealtime();
                if (now >= deadline) {
                    Utils.showToastShort(str("morphe_music_replace_song_unavailable"));
                    return;
                }
                MediaSession current = session.get();
                MediaController c = current == null ? null : current.getController();
                var info = c == null ? null : c.getPlaybackInfo();
                var m = c == null ? null : c.getMetadata();
                var state = c == null ? null : c.getPlaybackState();
                long time = VideoInformation.getVideoTime();
                if (info != null && info.getPlaybackType() == MediaController.PlaybackInfo.PLAYBACK_TYPE_LOCAL
                        && state != null && state.getState() == PlaybackState.STATE_PLAYING
                        && m != null && target.equals(m.getString(MediaMetadata.METADATA_KEY_MEDIA_ID))
                        && target.equals(VideoInformation.getVideoId()) && time >= 0) {
                    if (previous == current && epoch == interruptions && progressed(position, time, now - sampledAt)) {
                        String title = m.getString(MediaMetadata.METADATA_KEY_TITLE);
                        String artist = m.getString(MediaMetadata.METADATA_KEY_ARTIST);
                        long duration = m.getLong(MediaMetadata.METADATA_KEY_DURATION);
                        var track = new PlaylistDisplay.Track(title, artist,
                                "https://i.ytimg.com/vi/" + target + "/default.jpg", duration / 1000);
                        if (ReplacementMetadata.valid(track)) {
                            // Only fetch a native renderer for an explicit, verified user preview.
                            Utils.runOnBackgroundThread(() -> {
                                byte[] renderer = null;
                                try {
                                    renderer = app.morphe.extension.music.patches.album.AlbumRequests
                                            .getSongs(java.util.List.of(target), 12_000).get(target);
                                } catch (RuntimeException ignored) { }
                                final byte[] ready = renderer;
                                Utils.runOnMainThread(() -> {
                                    if (!PlaylistReplacement.enabled()
                                            || revision != PlaylistReplacement.editRevision.get()) return;
                                    if (!PlaylistReplacement.mappings.put(entry, target, track, ready)) {
                                        Utils.showToastShort(str("morphe_music_replace_song_unavailable"));
                                        return;
                                    }
                                    PlaylistReplacement.queueChanged();
                                    Utils.showToastShort(str("morphe_music_replace_song_saved"));
                                });
                            });
                            return;
                        }
                    }
                    previous = current;
                    position = time;
                    sampledAt = now;
                    epoch = interruptions;
                } else previous = null;
                Utils.runOnMainThreadDelayed(this, 1000);
            }
        }, 1000);
    }
}
