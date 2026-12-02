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
import org.json.JSONObject;
import app.morphe.extension.music.shared.WebRequests;
import app.morphe.extension.shared.Utils;

import static app.morphe.extension.music.patches.AndroidAutoBrowseResponseParser.*;
import static app.morphe.extension.music.patches.EnableAudioVideoSwitchPatch.*;

public final class PlaylistDisplay {
    record Track(String title, String artist, String artwork, long seconds) {}
    private static final HashMap<String,Track> tracks = new HashMap<>();
    private static final HashSet<String> requested = new HashSet<>();

    // Only tokens created on this device can recover an identity from a converted row menu.
    private static final int MENU_OCCURRENCE = 500_000_012;
    private static final int MAX_OPENABLE_MENU_TOKENS = 2048;
    private static final LinkedHashMap<String, PlaylistTagsProto.Entry> menuEntries = new LinkedHashMap<>();

    static PlaylistTagsProto.Entry menuEntry(byte[] payload) {
        var nativeEntry = PlaylistTagsProto.menuEntry(payload);
        if (payload == null || payload.length > 512 * 1024) return nativeEntry;
        try {
            var token = new ProtoMessage(payload).stringField(MENU_OCCURRENCE);
            if (token.isEmpty()) return nativeEntry;
            synchronized (menuEntries) {
                var entry = menuEntries.get(token);
                return entry != null && PlaylistTagsProto.menuAgreesWith(payload, entry) ? entry : null;
            }
        } catch (IllegalArgumentException malformed) {
            return null;
        }
    }

    static byte[] markMenu(byte[] menu, PlaylistTagsProto.Entry entry) {
        if (!PlaylistTagsProto.menuAgreesWith(menu, entry)) return menu;
        if (PlaylistTagsProto.menuEntry(menu) != null) return menu;
        String token = UUID.randomUUID().toString();
        try {
            var out = new ByteArrayOutputStream(menu.length + 48);
            out.write(menu);
            var coded = CodedOutputStream.newInstance(out);
            coded.writeString(MENU_OCCURRENCE, token);
            coded.flush();
            synchronized (menuEntries) {
                menuEntries.put(token, entry);
                if (menuEntries.size() > MAX_OPENABLE_MENU_TOKENS)
                    menuEntries.remove(menuEntries.keySet().iterator().next());
            }
            return out.toByteArray();
        } catch (IOException ex) {
            return menu;
        }
    }

    static Track verify(String id) throws Exception {
        synchronized (PlaylistDisplay.class) {
            Track cached = tracks.get(id);
            if (cached != null) return cached;
        }
        JSONObject response = WebRequests.requestWebRemix(INNERTUBE_URL + "player" + INNERTUBE_KEY_QUERY,
                new JSONObject().put("videoId", id));
        if (!"OK".equals(response.getJSONObject("playabilityStatus").optString("status"))) return null;
        JSONObject details = response.getJSONObject("videoDetails");
        if (!id.equals(details.getString("videoId"))) return null;
        var thumbnails = details.getJSONObject("thumbnail").getJSONArray("thumbnails");
        var track = new Track(details.getString("title"), details.getString("author"),
                thumbnails.getJSONObject(thumbnails.length() - 1).getString("url"), details.getLong("lengthSeconds"));
        if (track.title.isBlank() || track.seconds < 0 || !track.artwork.startsWith("https://")) return null;
        synchronized (PlaylistDisplay.class) { tracks.put(id, track); }
        return track;
    }

    static synchronized void prepare(String id) {
        if (!PlaylistReplacement.enabled() || tracks.containsKey(id) || !requested.add(id)) return;
        Utils.runOnBackgroundThread(() -> {
            try {
                if (PlaylistReplacement.enabled()) verify(id);
            } catch (Exception ignored) { /* Render the native source when metadata is unavailable. */ }
        });
    }

    /** Runs before native binding. No view reference survives row recycling. */
    public static byte[] element(byte[] bytes) {
        if (bytes == null || bytes.length > 512 * 1024 || !PlaylistReplacement.enabled()) return bytes;
        try {
            return path(bytes, row -> {
                var entry = PlaylistTagsProto.entry(new ProtoMessage(row).messageField(RESULT_TAP).serializedBytes());
                if (entry == null) return row;
                byte[] identified = path(row, menu -> markMenu(menu, entry),
                        RESULT_MENU, INNERTUBE_COMMAND, MENU_ENDPOINT, MENU_CONTENT, MENU);
                String id = PlaylistReplacement.mappings.get(entry);
                if (id == null) return identified;
                prepare(id);
                Track track;
                synchronized (PlaylistDisplay.class) { track = tracks.get(id); }
                if (track == null) return identified;
                byte[] result = replaceQueueActions(render(identified, track), entry.video(), id);
                return PlaylistReplacement.enabled() && id.equals(PlaylistReplacement.mappings.get(entry))
                        ? result : identified;
            }, ELEMENT_TYPE, COMPONENT_TYPE, COMPONENT_MODEL, RESULT_ROWS, RESULT_ROWS_ITEMS);
        } catch (IllegalArgumentException malformed) { return bytes; }
    }

    static byte[] render(byte[] row, Track t) {
        String duration = String.format(java.util.Locale.ROOT, "%d:%02d", t.seconds / 60, t.seconds % 60);
        byte[] result = path(row, old -> utf8(t.title), RESULT_TITLE);
        result = path(result, old -> utf8(t.artist + " • " + duration), RESULT_SUBTITLE);
        return path(result, old -> utf8(t.artwork), RESULT_IMAGE, IMAGE_CONTENT, 1, 1);
    }

    static byte[] replaceQueueActions(byte[] row, String originalId, String targetId) {
        byte[] original = utf8(originalId);
        byte[] target = utf8(targetId);
        UnaryOperator<byte[]> swap = id -> Arrays.equals(original, id) ? target : id;
        return path(row, menu -> {
            for (int item : new int[]{66441155, 77258115}) {
                menu = path(menu, command -> {
                    byte[] direct = path(command, swap, 1);
                    return path(direct, swap, 4, WATCH, 1);
                }, 1, item, 3, 163162354, 1);
            }
            return menu;
        }, RESULT_MENU, INNERTUBE_COMMAND, MENU_ENDPOINT, MENU_CONTENT, MENU);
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
