package app.morphe.extension.music.patches;

import com.google.protobuf.CodedInputStream;
import com.google.protobuf.CodedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;
import java.util.HashMap;
import java.util.function.UnaryOperator;
import java.util.LinkedHashMap;
import java.util.UUID;
import app.morphe.extension.shared.Utils;

import static app.morphe.extension.music.patches.AndroidAutoBrowseResponseParser.*;

public final class PlaylistDisplay {
    record Track(String title, String artist, String artwork, long seconds) {}
    private static final HashMap<String,Track> tracks = new HashMap<>();
    private static final HashSet<String> requested = new HashSet<>();

    // Only tokens created on this device can recover an identity from a converted row menu.
    private static final int MENU_OCCURRENCE = 500_000_012;
    private static final int MAX_OPENABLE_MENU_TOKENS = 2048;
    private record MenuSource(PlaylistTagsProto.Entry entry, long type) {}
    private static final LinkedHashMap<String, MenuSource> menuEntries = new LinkedHashMap<>();

    static PlaylistTagsProto.Entry menuEntry(byte[] payload) {
        var nativeEntry = PlaylistTagsProto.menuEntry(payload);
        if (payload == null || payload.length > 512 * 1024) return nativeEntry;
        try {
            var token = new ProtoMessage(payload).stringField(MENU_OCCURRENCE);
            if (token.isEmpty()) {
                PlaylistReplacement.observe("menu row marker absent");
                return nativeEntry;
            }
            synchronized (menuEntries) {
                var source = menuEntries.get(token);
                var entry = source == null ? null : source.entry();
                boolean agrees = entry != null && PlaylistTagsProto.menuAgreesWith(payload, entry);
                PlaylistReplacement.observe(entry == null ? "menu row marker expired" :
                        agrees ? "menu row marker matched" : "menu row marker conflict");
                return agrees ? entry : null;
            }
        } catch (IllegalArgumentException malformed) {
            return null;
        }
    }

    static boolean videoMenu(byte[] payload, PlaylistTagsProto.Entry entry) {
        if (payload == null || payload.length > 512 * 1024) return false;
        try {
            String token = new ProtoMessage(payload).stringField(MENU_OCCURRENCE);
            if (!token.isEmpty()) {
                synchronized (menuEntries) {
                    var source = menuEntries.get(token);
                    return source != null && source.entry().equals(entry)
                            && PlaylistVideoType.eligible(source.type());
                }
            }
            return PlaylistVideoType.eligible(PlaylistVideoType.fromMenu(payload, entry.video()));
        } catch (IllegalArgumentException malformed) { return false; }
    }

    static byte[] markMenu(byte[] menu, PlaylistTagsProto.Entry entry) {
        return markMenu(menu, entry, PlaylistVideoType.fromMenu(menu, entry.video()));
    }

    static byte[] markMenu(byte[] menu, PlaylistTagsProto.Entry entry, long type) {
        if (!PlaylistTagsProto.menuAgreesWith(menu, entry)) return menu;
        if (PlaylistTagsProto.menuEntry(menu) != null && type == PlaylistVideoType.UNKNOWN) return menu;
        if (!new ProtoMessage(menu).stringField(MENU_OCCURRENCE).isEmpty()) return menu;
        String token = UUID.randomUUID().toString();
        try {
            var out = new ByteArrayOutputStream(menu.length + 48);
            out.write(menu);
            var coded = CodedOutputStream.newInstance(out);
            coded.writeString(MENU_OCCURRENCE, token);
            coded.flush();
            synchronized (menuEntries) {
                menuEntries.put(token, new MenuSource(entry, type));
                if (menuEntries.size() > MAX_OPENABLE_MENU_TOKENS)
                    menuEntries.remove(menuEntries.keySet().iterator().next());
            }
            return out.toByteArray();
        } catch (IOException ex) {
            return menu;
        }
    }

    static synchronized void remember(String id, Track track) {
        tracks.put(id, track);
        Utils.runOnMainThread(() -> PlaylistShelfBinding.refresh(null, id));
    }

    static synchronized Track track(String id) { return tracks.get(id); }

    static synchronized void prepare(String id) {
        if (!PlaylistReplacement.enabled() || tracks.containsKey(id) || !requested.add(id)) return;
        Utils.runOnBackgroundThread(() -> {
            try {
                if (!PlaylistReplacement.enabled()) return;
                var row = EnableAudioVideoSwitchPatch.loadTrack(id);
                if (row == null || !id.equals(row.videoId()) || row.artist().isBlank() || row.title().isBlank()
                        || !row.duration().matches("[0-9]{1,3}(:[0-5][0-9]){1,2}")) return;
                long seconds = 0;
                for (String part : row.duration().split(":")) seconds = 60 * seconds + Integer.parseInt(part);
                remember(id, new Track(row.title(), row.artist(), "https://i.ytimg.com/vi/" + id + "/default.jpg", seconds));
            } catch (Exception ex) {
                PlaylistReplacement.observe("playlist metadata unavailable");
            }
        });
    }

    /** Runs before native binding. No view reference survives row recycling. */
    public static byte[] element(byte[] bytes) {
        if (bytes == null || bytes.length > 512 * 1024 || !PlaylistReplacement.enabled()) return bytes;
        try {
            byte[] result = path(bytes, PlaylistDisplay::elementRow,
                    ELEMENT_TYPE, COMPONENT_TYPE, COMPONENT_MODEL, RESULT_ROWS, RESULT_ROWS_ITEMS);
            return path(result, PlaylistDisplay::elementRow,
                    ELEMENT_TYPE, COMPONENT_TYPE, COMPONENT_MODEL, ROW_SHELF, ROW_SHELF_ITEMS);
        } catch (IllegalArgumentException malformed) { return bytes; }
    }

    private static byte[] elementRow(byte[] row) {
        var tap = new ProtoMessage(row).messageField(RESULT_TAP);
        var entry = PlaylistTagsProto.entry(tap.serializedBytes());
        PlaylistReplacement.observe(entry == null ? "playlist row missing identity" : "playlist row identity verified");
        if (entry == null) return row;
        long type = PlaylistVideoType.fromTap(tap, entry.video());
        byte[] identified = path(row, menu -> markMenu(menu, entry,
                        type == PlaylistVideoType.UNKNOWN ? PlaylistVideoType.fromMenu(menu, entry.video()) : type),
                RESULT_MENU, INNERTUBE_COMMAND, MENU_ENDPOINT, MENU_CONTENT, MENU);
        String id = PlaylistReplacement.mappings.get(entry);
        if (id == null) return identified;
        prepare(id);
        Track track;
        synchronized (PlaylistDisplay.class) { track = tracks.get(id); }
        byte[] result = replaceQueueActions(track == null ? identified : render(identified, track), entry.video(), id);
        return PlaylistReplacement.enabled() && id.equals(PlaylistReplacement.mappings.get(entry))
                ? result : identified;
    }

    static byte[] render(byte[] row, Track t) {
        // Keep the native row intact unless all replacement metadata is available.
        if (t.title.isBlank() || t.artist.isBlank() || t.artwork.isBlank() || t.seconds < 0) return row;
        String duration = String.format(java.util.Locale.ROOT, "%d:%02d", t.seconds / 60, t.seconds % 60);
        byte[] result = path(row, old -> utf8(t.title), RESULT_TITLE);
        result = path(result, old -> utf8(t.artist + " • " + duration), RESULT_SUBTITLE);
        return path(result, old -> utf8(t.artwork), RESULT_IMAGE, IMAGE_CONTENT, 1, 1);
    }

    static byte[] replaceQueueActions(byte[] row, String originalId, String targetId) {
        return path(row, menu -> queueMenu(menu, originalId, targetId),
                RESULT_MENU, INNERTUBE_COMMAND, MENU_ENDPOINT, MENU_CONTENT, MENU);
    }

    static byte[] queueMenu(byte[] menu, String originalId, String targetId) {
        byte[] original = utf8(originalId);
        byte[] target = utf8(targetId);
        UnaryOperator<byte[]> swap = id -> Arrays.equals(original, id) ? target : id;
        for (int item : new int[]{66441108, 66441155, 77258115}) {
            menu = path(menu, command -> {
                byte[] direct = path(command, swap, 1);
                return path(direct, swap, 4, WATCH, 1);
            }, 1, item, 3, 163162354, 1);
        }
        return menu;
    }

    private static byte[] utf8(String value) { return value.getBytes(StandardCharsets.UTF_8); }

    /** Preserve every unknown field and only allocate an output buffer for a changed branch. */
    static byte[] path(byte[] message, UnaryOperator<byte[]> transform, int... fields) {
        return rewrite(message, transform, fields, 0);
    }
    private static byte[] rewrite(byte[] bytes, UnaryOperator<byte[]> transform, int[] fields, int depth) {
        var in = CodedInputStream.newInstance(bytes);
        ByteArrayOutputStream out = null;
        int copied = 0;
        try {
            while (!in.isAtEnd()) {
                int start = in.getTotalBytesRead();
                int tag = in.readTag();
                if (tag != (fields[depth] << 3 | 2)) {
                    if (!in.skipField(tag)) throw new IllegalArgumentException();
                    continue;
                }
                byte[] original = in.readByteArray();
                byte[] value = depth + 1 == fields.length ? transform.apply(original)
                        : rewrite(original, transform, fields, depth + 1);
                if (value == original || Arrays.equals(original, value)) continue;
                if (out == null) out = new ByteArrayOutputStream();
                out.write(bytes, copied, start - copied);
                var coded = CodedOutputStream.newInstance(out);
                coded.writeByteArray(fields[depth], value);
                coded.flush();
                copied = in.getTotalBytesRead();
            }
            if (out == null) return bytes;
            out.write(bytes, copied, bytes.length - copied);
            return out.toByteArray();
        } catch (IOException ex) { throw new IllegalArgumentException(ex); }
    }
}
