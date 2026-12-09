package app.morphe.extension.music.patches;

import com.google.protobuf.CodedInputStream;
import com.google.protobuf.CodedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.function.UnaryOperator;

import static app.morphe.extension.music.patches.AndroidAutoBrowseResponseParser.*;

public final class PlaylistDisplay {
    record Track(String title, String artist, String artwork, long seconds) {
        String subtitle() {
            long remainder = seconds % 60;
            return artist + " • " + seconds / 60 + ":" + (remainder < 10 ? "0" : "") + remainder;
        }
    }

    // Local unknown proto field travels with this exact native menu, including model copies.
    private static final int MENU_OCCURRENCE = 500_000_012;
    private static final int[] MENU_COMMAND_RENDERERS = {66_441_108, 66_441_155, 77_258_115, 77_262_503};
    private record MenuSource(PlaylistTagsProto.Entry entry, long type, String displayed) {}

    private static MenuSource source(byte[] payload) {
        var marker = new ProtoMessage(payload).messageField(MENU_OCCURRENCE);
        if (marker.isEmpty()) return null;
        var entry = new PlaylistTagsProto.Entry(marker.stringField(1), marker.stringField(2), marker.stringField(3));
        String displayed = marker.stringField(4);
        long type = marker.varintField(5);
        if (!PlaylistTagsProto.isPlaylistId(entry.playlist()) || !GlobalSongMappings.validId(entry.video())
                || !GlobalSongMappings.validId(displayed) || !PlaylistVideoType.eligible(type)) return null;
        return new MenuSource(entry, type, displayed);
    }

    static PlaylistTagsProto.Entry menuEntry(byte[] payload) {
        if (payload == null || payload.length > 512 * 1024) return null;
        try {
            var source = source(payload);
            String headerId = app.morphe.extension.music.patches.components.SongMenuFilter.findLikeButtonVideoId(payload);
            if (source == null) return PlaylistTagsProto.menuEntry(payload, headerId);
            if (headerId != null && !source.displayed().equals(headerId)) return null;
            return PlaylistTagsProto.menuAgreesWith(payload, source.entry(), source.displayed()) ? source.entry() : null;
        } catch (IllegalArgumentException malformed) { return null; }
    }

    static String menuDiagnostic(byte[] payload) {
        if (payload == null || payload.length > 512 * 1024) return "token=unavailable";
        try { return "token=" + (source(payload) == null ? "absent" : "local-source")
                + " headerId=" + app.morphe.extension.music.patches.components.SongMenuFilter.findLikeButtonVideoId(payload); }
        catch (IllegalArgumentException malformed) { return "token=malformed"; }
    }

    static long menuType(byte[] payload, PlaylistTagsProto.Entry entry) {
        if (payload == null || payload.length > 512 * 1024) return PlaylistVideoType.CONFLICT;
        try {
            var source = source(payload);
            if (source != null) return source.entry().equals(entry)
                    && PlaylistTagsProto.menuAgreesWith(payload, entry, source.displayed())
                    ? source.type() : PlaylistVideoType.CONFLICT;
            return PlaylistVideoType.fromMenu(payload, entry.video());
        } catch (IllegalArgumentException malformed) { return PlaylistVideoType.CONFLICT; }
    }

    static byte[] markMenu(byte[] menu, PlaylistTagsProto.Entry entry) {
        return markMenu(menu, entry, PlaylistVideoType.fromMenu(menu, entry.video()));
    }

    static byte[] markMenu(byte[] menu, PlaylistTagsProto.Entry entry, long type) {
        return markMenu(menu, entry, type, entry.video());
    }

    static byte[] markMenu(byte[] menu, PlaylistTagsProto.Entry entry, long type, String displayed) {
        if (!PlaylistVideoType.eligible(type) || !PlaylistTagsProto.menuAgreesWith(menu, entry, displayed)) return menu;
        var wanted = new MenuSource(entry, type, displayed);
        try { if (wanted.equals(source(menu))) return menu; }
        catch (IllegalArgumentException oldToken) { /* Replace a legacy ephemeral token. */ }
        byte[] marker = NativePlaylistReplacement.appendBytes(new byte[0], 1, utf8(entry.playlist()));
        marker = NativePlaylistReplacement.appendBytes(marker, 2, utf8(entry.occurrence()));
        marker = NativePlaylistReplacement.appendBytes(marker, 3, utf8(entry.video()));
        marker = NativePlaylistReplacement.appendBytes(marker, 4, utf8(displayed));
        try {
            var out = new ByteArrayOutputStream();
            out.write(marker);
            var coded = CodedOutputStream.newInstance(out);
            coded.writeUInt64(5, type);
            coded.flush();
            return NativePlaylistReplacement.appendBytes(NativePlaylistReplacement.without(menu, MENU_OCCURRENCE),
                    MENU_OCCURRENCE, out.toByteArray());
        } catch (IOException impossible) { return menu; }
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
        return replacementMenu(original, entry, type, selection.target(), selection.renderer());
    }

    static byte[] replacementMenu(byte[] original, PlaylistTagsProto.Entry entry, long type,
                                  String target, byte[] renderer) {
        byte[] nativeMenu = new ProtoMessage(renderer).messagePath(19, 66_439_850).serializedBytes();
        // All media actions come intact from B, including opaque Share/Like/Download params.
        // Never fall back to A's media menu with only its queue commands rewritten.
        byte[] result = NativePlaylistReplacement.without(nativeMenu, 1, MENU_OCCURRENCE);
        for (var item : new ProtoMessage(nativeMenu).repeatedMessageField(1)) {
            if (!isPlaylistRemoval(item))
                result = NativePlaylistReplacement.appendBytes(result, 1, item.serializedBytes());
        }
        for (var item : new ProtoMessage(original).repeatedMessageField(1)) {
            if (!entry.occurrence().isEmpty() && PlaylistTagsProto.isRemoveAction(item, entry))
                result = NativePlaylistReplacement.appendBytes(result, 1, item.serializedBytes());
        }
        return markMenu(result, entry, type, target);
    }

    private static boolean isPlaylistRemoval(ProtoMessage item) {
        for (int renderer : MENU_COMMAND_RENDERERS) {
            for (var action : item.messagePath(renderer, 3, 60_666_189).repeatedMessageField(2)) {
                if (action.varintField(6) == 2) return true;
            }
        }
        return false;
    }

    static boolean isAddToQueue(ProtoMessage row) {
        for (int renderer : MENU_COMMAND_RENDERERS) {
            if (row.messagePath(renderer, 3, 163_162_354).varintField(2) == 2) return true;
        }
        return false;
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
