package app.morphe.extension.music.patches;

/** Reads the source item's native MusicVideoType, never the title or current player mode. */
final class PlaylistVideoType {
    private static final int WATCH = 48_687_757;
    private static final int INNERTUBE_COMMAND = 169_495_254;
    private static final int SUPPORTED_CONFIGS = 136_656_028;
    private static final int MUSIC_CONFIG = 136_657_325;
    private static final int MUSIC_VIDEO_TYPE = 2;
    private static final int QUEUE_ADD = 163_162_354;
    static final long UNKNOWN = 0;
    static final long CONFLICT = -1;
    private static final long OMV = 2;
    private static final long UGC = 3;
    private static final int[] MENU_RENDERERS = {66_441_108, 66_441_155, 77_258_115, 77_262_503};

    private PlaylistVideoType() {}

    static boolean eligible(long type) {
        return type == OMV || type == UGC;
    }

    static long merge(long a, long b) {
        if (a == CONFLICT || b == CONFLICT) return CONFLICT;
        if (a == UNKNOWN) return b;
        if (b == UNKNOWN) return a;
        return a == b ? a : CONFLICT;
    }

    private static long watchType(ProtoMessage command, String source) {
        return fromWatch(command.messageField(WATCH), source);
    }

    static long fromWatch(ProtoMessage watch, String source) {
        if (!GlobalSongMappings.validId(source)) return UNKNOWN;
        try {
            if (!source.equals(watch.stringField(1))) return UNKNOWN;
            return watch.messagePath(SUPPORTED_CONFIGS, MUSIC_CONFIG).varintField(MUSIC_VIDEO_TYPE);
        } catch (IllegalArgumentException malformed) { return CONFLICT; }
    }

    static long fromTap(ProtoMessage command, String source) {
        if (!GlobalSongMappings.validId(source)) return UNKNOWN;
        try {
            return merge(watchType(command, source),
                    watchType(command.messageField(INNERTUBE_COMMAND), source));
        } catch (IllegalArgumentException malformed) {
            return CONFLICT;
        }
    }

    /** Queue payloads can be a command or a playlist-panel row with a navigation endpoint. */
    static long fromRow(byte[] bytes, String source) {
        if (bytes == null || bytes.length > 512 * 1024) return UNKNOWN;
        try {
            var row = new ProtoMessage(bytes);
            long type = fromTap(row, source);
            // The shared playlist queue schema defines Video.navigation_endpoint as field 7.
            return merge(type, fromTap(row.messageField(7), source));
        } catch (IllegalArgumentException malformed) {
            return CONFLICT;
        }
    }

    /** Only inspect known native action locations, not arbitrary strings or another video's ID. */
    static long fromMenu(byte[] bytes, String source) {
        if (bytes == null || bytes.length > 512 * 1024 || !GlobalSongMappings.validId(source))
            return UNKNOWN;
        try {
            long type = UNKNOWN;
            for (var item : new ProtoMessage(bytes).repeatedMessageField(1)) {
                for (int renderer : MENU_RENDERERS) {
                    var action = item.messagePath(renderer, 3);
                    type = merge(type, fromTap(action, source));
                    // QueueTarget.onEmptyQueue carries the native WatchEndpoint of the queued item.
                    var target = action.messagePath(QUEUE_ADD, 1);
                    var fallback = target.messageField(4);
                    long queueType = fromTap(fallback, source);
                    if (queueType != UNKNOWN && !source.equals(target.stringField(1))) return CONFLICT;
                    type = merge(type, queueType);
                    if (type == CONFLICT) return type;
                }
            }
            return type;
        } catch (IllegalArgumentException malformed) {
            return CONFLICT;
        }
    }
}
