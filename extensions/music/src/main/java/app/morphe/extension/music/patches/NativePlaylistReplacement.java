package app.morphe.extension.music.patches;

import com.google.protobuf.CodedInputStream;
import com.google.protobuf.CodedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Base64;
import java.util.function.Function;

/** Local WatchNext model transformation. Never edits a server playlist. */
public final class NativePlaylistReplacement {
    static final int MAX_RENDERER = 128 * 1024;
    private static final int WATCH = 48_687_757, VIDEO = 51_779_701;
    private static final int NAV = 7, ID = 10, SELECTED = 6, OCCURRENCE = 26, EDIT_PARAMS = 37;
    private static final int SOURCE = 500_000_031;
    private static final int LOCAL_QUEUE_WATCH = 500_000_032;
    private static final int[] PANEL = {7, 125_354_411, 7, 91_700_600, 1, 58_174_010, 4,
            278_751_218, 1, 50_631_000};
    private static final int[] PLACE = {2, 3, 13};
    private NativePlaylistReplacement() {}

    static boolean validRenderer(String id, byte[] bytes) {
        if (!GlobalSongMappings.validId(id) || bytes == null || bytes.length == 0 || bytes.length > MAX_RENDERER)
            return false;
        try {
            var row = new ProtoMessage(bytes);
            return id.equals(row.stringField(ID))
                    && id.equals(row.messagePath(NAV, WATCH).stringField(1))
                    && row.messageField(9).isEmpty()
                    && row.messageField(SOURCE).isEmpty();
        } catch (IllegalArgumentException malformed) { return false; }
    }

    static boolean hasMenu(byte[] renderer) {
        if (renderer == null) return false;
        try {
            return !new ProtoMessage(renderer).messagePath(19, 66_439_850).repeatedMessageField(1).isEmpty();
        } catch (IllegalArgumentException malformed) { return false; }
    }

    static String encode(String id, byte[] bytes) {
        return validRenderer(id, bytes) ? Base64.getEncoder().encodeToString(bytes) : null;
    }

    static byte[] decode(String id, String encoded) {
        if (encoded == null || encoded.length() > ((MAX_RENDERER + 2) / 3) * 4) return null;
        try {
            byte[] bytes = Base64.getDecoder().decode(encoded);
            return validRenderer(id, bytes) ? bytes : null;
        } catch (IllegalArgumentException malformed) { return null; }
    }

    /** Source entry survives native proto copies without changing its actual playback ID. */
    static PlaylistTagsProto.Entry sourceOf(byte[] bytes) {
        if (bytes == null || bytes.length > MAX_RENDERER * 2) return null;
        try {
            var row = new ProtoMessage(bytes);
            var marker = row.messageField(SOURCE);
            if (marker.isEmpty()) return null;
            String playlist = marker.stringField(1), occurrence = marker.stringField(2);
            String source = marker.stringField(3), target = marker.stringField(4);
            var watch = row.messagePath(NAV, WATCH);
            if (!PlaylistTagsProto.isPlaylistId(playlist) || occurrence.isEmpty()
                    || !GlobalSongMappings.validPair(source, target)
                    || !target.equals(row.stringField(ID)) || !target.equals(watch.stringField(1))
                    || !playlist.equals(watch.stringField(2)) || !occurrence.equals(watch.stringField(13))
                    || !occurrence.equals(row.stringField(OCCURRENCE))) return null;
            return new PlaylistTagsProto.Entry(playlist, occurrence, source);
        } catch (IllegalArgumentException malformed) { return null; }
    }

    /** Use the destination's real watch endpoint; never keep the source's stream/opaque params. */
    static byte[] watchAt(byte[] targetRenderer, byte[] sourceWatch, boolean keepPlace) {
        byte[] watch = new ProtoMessage(targetRenderer).messagePath(NAV, WATCH).serializedBytes();
        byte[] fresh = without(watch, 2, 3, 5, 7, 9, 13, 26, 79_857_908);
        return keepPlace ? appendVarint(appendFields(fresh, sourceWatch, PLACE), LOCAL_QUEUE_WATCH, 1) : fresh;
    }

    static boolean isLocalQueueWatch(byte[] watch) {
        return new ProtoMessage(watch).varintField(LOCAL_QUEUE_WATCH) == 1;
    }

    /** Preserve the original occurrence and selected state, but all media/menu data comes from B. */
    static byte[] replaceRow(byte[] sourceRow, byte[] targetRow, PlaylistTagsProto.Entry key) {
        try {
            var original = new ProtoMessage(sourceRow);
            byte[] sourceWatch = original.messagePath(NAV, WATCH).serializedBytes();
            var watch = new ProtoMessage(sourceWatch);
            String target = new ProtoMessage(targetRow).stringField(ID);
            if (!validRenderer(target, targetRow) || !GlobalSongMappings.validPair(key.video(), target)
                    || !key.playlist().equals(watch.stringField(2))
                    || !key.occurrence().equals(watch.stringField(13))
                    || !key.occurrence().equals(original.stringField(OCCURRENCE))
                    || (!key.video().equals(original.stringField(ID)) && !key.equals(sourceOf(sourceRow))))
                return sourceRow;
            byte[] targetWatch = watchAt(targetRow, sourceWatch, true);
            byte[] result = without(targetRow, SELECTED, OCCURRENCE, EDIT_PARAMS, SOURCE, NAV);
            // Do not copy source navigation metadata or target playlist-edit parameters.
            result = appendBytes(result, NAV, appendBytes(new byte[0], WATCH, targetWatch));
            result = appendFields(result, sourceRow, new int[]{SELECTED, OCCURRENCE});
            result = PlaylistDisplay.path(result, menu -> PlaylistDisplay.replacementMenu(
                    original.messagePath(19, 66_439_850).serializedBytes(), key, target, targetRow),
                    19, 66_439_850);
            byte[] marker = appendBytes(new byte[0], 1, utf8(key.playlist()));
            marker = appendBytes(marker, 2, utf8(key.occurrence()));
            marker = appendBytes(marker, 3, utf8(key.video()));
            marker = appendBytes(marker, 4, utf8(target));
            return appendBytes(result, SOURCE, marker);
        } catch (IllegalArgumentException malformed) { return sourceRow; }
    }

    /** Entry point used before the native model constructor. Null means unchanged. */
    public static byte[] rewrite(Object response) {
        if (ReplacementPreview.verifying() || !PlaylistReplacement.enabled()
                || PlaylistReplacement.mappings.isEmpty()) return null;
        long version = PlaylistReplacement.mappings.version;
        try {
            byte[] bytes = PlaylistTagsPatch.serialize(response);
            if (bytes == null || bytes.length > 8 * 1024 * 1024) return null;
            byte[] result = rewriteResponse(bytes, PlaylistReplacement.mappings::selection);
            return result == bytes || version != PlaylistReplacement.mappings.version
                    || !PlaylistReplacement.enabled() ? null : result;
        } catch (RuntimeException malformed) { return null; }
    }

    static byte[] rewriteResponse(byte[] bytes, Function<PlaylistTagsProto.Entry, PlaylistMappings.Selection> lookup) {
        var current = new ProtoMessage(bytes).messagePath(9, WATCH);
        String playing = current.stringField(1), occurrence = current.stringField(13);
        int[] currentIndex = {-1};
        byte[] rewritten = PlaylistDisplay.path(bytes, panel -> {
            String playlist = new ProtoMessage(panel).stringField(5);
            if (!PlaylistTagsProto.isPlaylistId(playlist)) return panel;
            byte[] rows = PlaylistDisplay.path(panel, row -> {
                try {
                    var original = new ProtoMessage(row);
                    var watch = original.messagePath(NAV, WATCH);
                    var key = sourceOf(row);
                    String id = original.stringField(ID);
                    if (key == null) {
                        String setId = original.stringField(OCCURRENCE);
                        if (!GlobalSongMappings.validId(id) || !id.equals(watch.stringField(1))
                                || setId.isEmpty() || !setId.equals(watch.stringField(13))
                                || !playlist.equals(watch.stringField(2))) return row;
                        key = new PlaylistTagsProto.Entry(playlist, setId, id);
                    }
                    if (!playlist.equals(key.playlist())) return row;
                    var choice = lookup.apply(key);
                    if (choice == null || choice.target().equals(id)) return row;
                    // The current player may already be loading A. Never relabel it B.
                    if ((original.varintField(SELECTED) != 0 || key.occurrence().equals(occurrence))
                            && !choice.target().equals(playing)) return row;
                    return replaceRow(row, choice.renderer(), key);
                } catch (IllegalArgumentException malformed) { return row; }
            }, 2, VIDEO);
            if (occurrence.isEmpty() || !playlist.equals(current.stringField(2))) return rows;
            // WatchNext can acknowledge B and A's occurrence but select the first playlist row.
            int index = mappedCurrentIndex(rows, playing, occurrence, lookup);
            if (index < 0) return rows;
            currentIndex[0] = index;
            return PlaylistDisplay.path(rows, row -> {
                var video = new ProtoMessage(row);
                boolean selected = occurrence.equals(video.stringField(OCCURRENCE));
                if (selected == (video.varintField(SELECTED) != 0)) return row;
                return appendVarint(without(row, SELECTED), SELECTED, selected ? 1 : 0);
            }, 2, VIDEO);
        }, PANEL);
        if (currentIndex[0] < 0 || currentIndex[0] == current.varintField(3, -1)) return rewritten;
        return PlaylistDisplay.path(rewritten, watch -> appendVarint(without(watch, 3), 3, currentIndex[0]), 9, WATCH);
    }

    /** Only a uniquely located replacement of this occurrence can select a different row. */
    private static int mappedCurrentIndex(byte[] panel, String playing, String occurrence,
                                          Function<PlaylistTagsProto.Entry, PlaylistMappings.Selection> lookup) {
        int index = -1;
        for (var item : new ProtoMessage(panel).repeatedMessageField(2)) {
            var row = item.messageField(VIDEO);
            if (!occurrence.equals(row.stringField(OCCURRENCE))) continue;
            if (index >= 0 || !playing.equals(row.stringField(ID))) return -1;
            var source = sourceOf(row.serializedBytes());
            var choice = source == null ? null : lookup.apply(source);
            if (choice == null || !playing.equals(choice.target())) return -1;
            long nativeIndex = row.messagePath(NAV, WATCH).varintField(3, -1);
            if (nativeIndex < 0 || nativeIndex > Integer.MAX_VALUE) return -1;
            index = (int) nativeIndex;
        }
        return index;
    }

    /** Reuse the queue's native artwork on playlist layouts with a different renderer. */
    static PlaylistDisplay.Track withNativeArtwork(PlaylistDisplay.Track track, byte[] renderer) {
        if (renderer == null) return track;
        try {
            String artwork = "";
            long width = 0;
            String fallback = track.artwork();
            for (var image : new ProtoMessage(renderer).messageField(3).repeatedMessageField(1)) {
                String url = image.stringField(1);
                if (!ReplacementMetadata.artwork(url)) continue;
                long candidateWidth = image.varintField(2);
                if (candidateWidth > width && candidateWidth <= 512) {
                    width = candidateWidth;
                    artwork = url;
                }
                if (fallback.equals(track.artwork())) fallback = url;
            }
            return new PlaylistDisplay.Track(track.title(), track.artist(),
                    artwork.isEmpty() ? fallback : artwork, track.seconds());
        } catch (IllegalArgumentException malformed) {
            return track;
        }
    }

    static byte[] without(byte[] bytes, int... excluded) {
        return filter(bytes, excluded, false);
    }
    private static byte[] appendFields(byte[] base, byte[] source, int[] fields) {
        byte[] kept = filter(source, fields, true);
        var out = new ByteArrayOutputStream(base.length + kept.length);
        out.write(base, 0, base.length);
        out.write(kept, 0, kept.length);
        return out.toByteArray();
    }
    private static byte[] filter(byte[] bytes, int[] fields, boolean keep) {
        var in = CodedInputStream.newInstance(bytes);
        var out = new ByteArrayOutputStream(bytes.length);
        try {
            while (!in.isAtEnd()) {
                int start = in.getTotalBytesRead();
                int tag = in.readTag();
                boolean match = false;
                for (int field : fields) if (tag >>> 3 == field) { match = true; break; }
                if (!in.skipField(tag)) throw new IllegalArgumentException("Invalid field");
                if (match == keep) out.write(bytes, start, in.getTotalBytesRead() - start);
            }
            return out.toByteArray();
        } catch (IOException malformed) { throw new IllegalArgumentException(malformed); }
    }
    static byte[] appendBytes(byte[] base, int field, byte[] value) {
        try {
            var out = new ByteArrayOutputStream(base.length + value.length + 10);
            out.write(base);
            var coded = CodedOutputStream.newInstance(out);
            coded.writeByteArray(field, value);
            coded.flush();
            return out.toByteArray();
        } catch (IOException impossible) { throw new IllegalArgumentException(impossible); }
    }
    private static byte[] appendVarint(byte[] base, int field, int value) {
        try {
            var out = new ByteArrayOutputStream(base.length + 10);
            out.write(base);
            var coded = CodedOutputStream.newInstance(out);
            coded.writeUInt32(field, value);
            coded.flush();
            return out.toByteArray();
        } catch (IOException impossible) {
            throw new IllegalArgumentException(impossible);
        }
    }
    private static byte[] utf8(String value) {
        return value.getBytes(java.nio.charset.StandardCharsets.UTF_8);
    }
}
