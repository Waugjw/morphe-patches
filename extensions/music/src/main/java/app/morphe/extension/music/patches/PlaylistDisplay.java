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
import org.json.JSONArray;
import java.net.SocketTimeoutException;
import app.morphe.extension.shared.Logger;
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

    static Track verify(String id) {
        synchronized (PlaylistDisplay.class) {
            Track cached = tracks.get(id);
            if (cached != null) return cached;
        }
        String firstFailure;
        try {
            JSONObject response = WebRequests.requestWebRemix(INNERTUBE_URL + "player" + INNERTUBE_KEY_QUERY,
                    new JSONObject().put("videoId", id));
            firstFailure = failure(response, id);
            if (firstFailure == null) return cache(id, metadata(response, id));
            // Explicit access and availability restrictions must not be retried as another client.
            if (firstFailure.startsWith("playability:")
                    && !firstFailure.equals("playability:ERROR")) {
                logFailure("WEB_REMIX " + firstFailure);
                return null;
            }
        } catch (Exception ex) {
            firstFailure = requestFailure(ex);
        }
        try {
            JSONObject response = requestAndroidMusicPlayer(id);
            String failure = failure(response, id);
            if (failure == null) return cache(id, metadata(response, id));
            logFailure("WEB_REMIX " + firstFailure + ", ANDROID_MUSIC " + failure);
        } catch (Exception ex) {
            logFailure("WEB_REMIX " + firstFailure + ", ANDROID_MUSIC " + requestFailure(ex));
        }
        return null;
    }

    static String failure(JSONObject response, String id) {
        JSONObject status = response.optJSONObject("playabilityStatus");
        if (status == null || status.optString("status").isEmpty()) return "missing playability status";
        String value = status.optString("status");
        if (!"OK".equals(value)) return "playability:" + (value.matches("[A-Z_]{1,40}") ? value : "UNKNOWN");
        JSONObject details = response.optJSONObject("videoDetails");
        if (details == null || !id.equals(details.optString("videoId"))) return "missing or mismatched Video ID";
        return null;
    }

    static Track metadata(JSONObject response, String id) {
        JSONObject details = response.optJSONObject("videoDetails");
        if (details == null) return null;
        JSONObject thumbnail = details.optJSONObject("thumbnail");
        JSONArray images = thumbnail == null ? null : thumbnail.optJSONArray("thumbnails");
        String artwork = "";
        for (int i = images == null ? -1 : images.length() - 1; i >= 0; i--) {
            JSONObject image = images.optJSONObject(i);
            String url = image == null ? "" : image.optString("url");
            if (url.startsWith("https://")) {
                artwork = url;
                break;
            }
        }
        if (artwork.isEmpty()) artwork = "https://i.ytimg.com/vi/" + id + "/default.jpg";
        return new Track(details.optString("title"), details.optString("author"), artwork,
                details.optLong("lengthSeconds", -1));
    }

    private static synchronized Track cache(String id, Track track) {
        if (track == null || track.title.isBlank() || track.artist.isBlank() || track.seconds < 0) {
            logFailure("playable target has incomplete title, artist or duration");
            return null;
        }
        tracks.put(id, track);
        return track;
    }

    private static String requestFailure(Exception ex) {
        if (ex instanceof SocketTimeoutException) return "timeout";
        String message = ex.getMessage();
        if (message != null && message.matches("Request failed with status: [0-9]{3}")) return message;
        return "request or response failed (" + ex.getClass().getSimpleName() + ")";
    }

    private static String lastFailure;
    private static long lastFailureTime;
    private static synchronized void logFailure(String reason) {
        long now = android.os.SystemClock.elapsedRealtime();
        if (reason.equals(lastFailure) && now - lastFailureTime < 30_000) return;
        lastFailure = reason;
        lastFailureTime = now;
        Logger.printInfo(() -> "Manual song replacement verification: " + reason);
    }

    static synchronized void prepare(String id) {
        if (!PlaylistReplacement.enabled() || tracks.containsKey(id) || !requested.add(id)) return;
        Utils.runOnBackgroundThread(() -> {
            if (PlaylistReplacement.enabled()) verify(id);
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
