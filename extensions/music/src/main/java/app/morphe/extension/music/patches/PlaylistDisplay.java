package app.morphe.extension.music.patches;

import com.google.protobuf.CodedInputStream;
import com.google.protobuf.CodedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.function.UnaryOperator;
import java.util.LinkedHashMap;
import java.util.UUID;

import static app.morphe.extension.music.patches.AndroidAutoBrowseResponseParser.*;

public final class PlaylistDisplay {
    record Track(String title, String artist, String artwork, long seconds) {
        String subtitle() {
            long remainder = seconds % 60;
            return artist + " • " + seconds / 60 + ":" + (remainder < 10 ? "0" : "") + remainder;
        }
    }

    // Only tokens created on this device can recover an identity from a converted row menu.
    private static final int MENU_OCCURRENCE = 500_000_012;
    private static final int MAX_OPENABLE_MENU_TOKENS = 2048;
    private static final int[] MENU_COMMAND_RENDERERS = {66_441_108, 66_441_155, 77_258_115, 77_262_503};
    private record MenuSource(PlaylistTagsProto.Entry entry, long type) {}
    private static final LinkedHashMap<String, MenuSource> menuEntries = new LinkedHashMap<>();

    static PlaylistTagsProto.Entry menuEntry(byte[] payload) {
        var nativeEntry = PlaylistTagsProto.menuEntry(payload);
        if (payload == null || payload.length > 512 * 1024) return nativeEntry;
        try {
            var token = new ProtoMessage(payload).stringField(MENU_OCCURRENCE);
            if (token.isEmpty()) return nativeEntry;
            synchronized (menuEntries) {
                var source = menuEntries.get(token);
                var entry = source == null ? null : source.entry();
                boolean agrees = entry != null && PlaylistTagsProto.menuAgreesWith(payload, entry);
                return agrees ? entry : source == null ? nativeEntry : null;
            }
        } catch (IllegalArgumentException malformed) {
            return null;
        }
    }

    static long menuType(byte[] payload, PlaylistTagsProto.Entry entry) {
        if (payload == null || payload.length > 512 * 1024) return PlaylistVideoType.CONFLICT;
        try {
            String token = new ProtoMessage(payload).stringField(MENU_OCCURRENCE);
            if (!token.isEmpty()) {
                synchronized (menuEntries) {
                    var source = menuEntries.get(token);
                    if (source != null) return source.entry().equals(entry)
                            ? PlaylistVideoType.merge(source.type(), PlaylistVideoType.fromMenu(payload, entry.video()))
                            : PlaylistVideoType.CONFLICT;
                    if (!entry.equals(PlaylistTagsProto.menuEntry(payload))) return PlaylistVideoType.CONFLICT;
                }
            }
            return PlaylistVideoType.fromMenu(payload, entry.video());
        } catch (IllegalArgumentException malformed) { return PlaylistVideoType.CONFLICT; }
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
        var nativeMenu = new ProtoMessage(row).messagePath(RESULT_MENU, INNERTUBE_COMMAND,
                MENU_ENDPOINT, MENU_CONTENT, MENU);
        var entry = PlaylistTagsProto.menuEntry(tap.serializedBytes(), nativeMenu.serializedBytes());
        if (entry == null) return row;
        long type = PlaylistVideoType.merge(PlaylistVideoType.fromTap(tap, entry.video()),
                PlaylistVideoType.fromMenu(nativeMenu.serializedBytes(), entry.video()));
        if (!PlaylistVideoType.eligible(type)) return row;
        byte[] identified = path(row, menu -> markMenu(menu, entry, type),
                RESULT_MENU, INNERTUBE_COMMAND, MENU_ENDPOINT, MENU_CONTENT, MENU);
        var selection = PlaylistReplacement.mappings.selection(entry);
        if (selection == null) return identified;
        byte[] result = path(render(identified, selection.track()),
                menu -> replacementMenu(menu, entry, type, selection),
                RESULT_MENU, INNERTUBE_COMMAND, MENU_ENDPOINT, MENU_CONTENT, MENU);
        return PlaylistReplacement.enabled() && selection.equals(PlaylistReplacement.mappings.selection(entry))
                ? result : identified;
    }

    static byte[] render(byte[] row, Track t) {
        // Keep the native row intact unless all replacement metadata is available.
        if (!ReplacementMetadata.valid(t)) return row;
        byte[] result = path(row, old -> utf8(t.title), RESULT_TITLE);
        result = path(result, old -> utf8(t.subtitle()), RESULT_SUBTITLE);
        return path(result, old -> utf8(t.artwork), RESULT_IMAGE, IMAGE_CONTENT, 1, 1);
    }

    static byte[] replacementMenu(byte[] original, PlaylistTagsProto.Entry entry, long type,
                                  PlaylistMappings.Selection selection) {
        byte[] nativeMenu = new ProtoMessage(selection.renderer()).messagePath(19, 66_439_850).serializedBytes();
        if (!new ProtoMessage(nativeMenu).repeatedMessageField(1).isEmpty()
                && PlaylistTagsProto.menuAgreesWith(nativeMenu, entry)) {
            // The native destination menu supplies media actions. A playlist removal still
            // belongs to the original occurrence on the server.
            for (var item : new ProtoMessage(original).repeatedMessageField(1)) {
                if (PlaylistTagsProto.isRemoveAction(item, entry)) {
                    nativeMenu = NativePlaylistReplacement.appendBytes(nativeMenu, 1, item.serializedBytes());
                }
            }
            return markMenu(nativeMenu, entry, type);
        }
        return queueMenu(original, entry.video(), selection.target());
    }

    static boolean isAddToQueue(ProtoMessage row) {
        for (int renderer : MENU_COMMAND_RENDERERS) {
            if (row.messagePath(renderer, 3, 163_162_354).varintField(2) == 2) return true;
        }
        return false;
    }

    static byte[] queueMenu(byte[] menu, String originalId, String targetId) {
        byte[] original = utf8(originalId);
        byte[] target = utf8(targetId);
        UnaryOperator<byte[]> swap = id -> Arrays.equals(original, id) ? target : id;
        for (int item : MENU_COMMAND_RENDERERS) {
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
