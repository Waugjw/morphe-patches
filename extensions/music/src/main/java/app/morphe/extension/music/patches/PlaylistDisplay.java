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
import org.json.JSONObject;
import app.morphe.extension.music.shared.WebRequests;
import app.morphe.extension.shared.Utils;

import static app.morphe.extension.music.patches.AndroidAutoBrowseResponseParser.*;
import static app.morphe.extension.music.patches.EnableAudioVideoSwitchPatch.*;

public final class PlaylistDisplay {
    record Track(String title, String artist, String artwork, long seconds) {}
    private static final HashMap<String,Track> tracks = new HashMap<>();
    private static final HashSet<String> requested = new HashSet<>();

    static synchronized void prepare(String id) {
        if (!PlaylistReplacement.enabled() || !requested.add(id)) return;
        Utils.runOnBackgroundThread(() -> {
            try {
                if (!PlaylistReplacement.enabled()) return;
                JSONObject response = WebRequests.requestWebRemix(INNERTUBE_URL + "player" + INNERTUBE_KEY_QUERY,
                        new JSONObject().put("videoId", id));
                if (!"OK".equals(response.getJSONObject("playabilityStatus").optString("status"))) return;
                JSONObject details = response.getJSONObject("videoDetails");
                if (!id.equals(details.getString("videoId"))) return;
                var thumbnails = details.getJSONObject("thumbnail").getJSONArray("thumbnails");
                var track = new Track(details.getString("title"), details.getString("author"),
                        thumbnails.getJSONObject(thumbnails.length()-1).getString("url"), details.getLong("lengthSeconds"));
                if (track.seconds < 0 || !track.artwork.startsWith("https://")) return;
                synchronized (PlaylistDisplay.class) { tracks.put(id, track); }
            } catch (Exception ignored) { /* Render the native source when metadata is unavailable. */ }
        });
    }

    /** Runs before native binding. No view reference survives row recycling. */
    public static byte[] element(byte[] bytes) {
        if (bytes == null || bytes.length > 512 * 1024 || !PlaylistReplacement.enabled()
                || PlaylistReplacement.mappings.isEmpty()) return bytes;
        try {
            return path(bytes, row -> {
                var entry = PlaylistTagsProto.entry(new ProtoMessage(row).messageField(RESULT_TAP).serializedBytes());
                if (entry == null) return row;
                String id = PlaylistReplacement.mappings.get(entry);
                if (id == null) return row;
                prepare(id);
                Track track;
                synchronized (PlaylistDisplay.class) { track = tracks.get(id); }
                if (track == null) return row;
                byte[] result = replaceQueueActions(render(row, track), entry.video(), id);
                return PlaylistReplacement.enabled() && id.equals(PlaylistReplacement.mappings.get(entry)) ? result : row;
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
