package app.morphe.extension.music.patches;

import static app.morphe.extension.music.patches.AndroidAutoBrowseResponseParser.*;
import static app.morphe.extension.music.patches.PlaylistDisplay.path;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.WeakHashMap;
import app.morphe.extension.shared.innertube.Menu.MenuText;
import app.morphe.extension.shared.innertube.Menu.MenuTextRun;

/** Original native inputs belong to the latest bind of this particular holder. */
public final class PlaylistShelfBinding {
    public interface Holder { void patch_rebindPlaylistRow(Object context, Object row); }
    private record Binding(WeakReference<Object> context, Object row, PlaylistTagsProto.Entry key) {}
    private static final WeakHashMap<Holder, Binding> bound = new WeakHashMap<>();

    public static byte[] bind(Holder holder, Object context, Object source) {
        bound.remove(holder);
        if (!PlaylistReplacement.enabled()) return null;
        byte[] bytes = PlaylistTagsPatch.serialize(source);
        if (bytes == null) return null;
        try {
            var row = new ProtoMessage(bytes);
            var tap = row.messageField(SHELF_ITEM_TAP);
            var menu = row.messagePath(SHELF_ITEM_MENU, MENU);
            var key = PlaylistTagsProto.entry(tap.serializedBytes());
            var menuKey = PlaylistTagsProto.menuEntry(menu.serializedBytes());
            if (key == null) {
                if (menuKey == null || !menuKey.video().equals(tap.messageField(WATCH).stringField(1))
                        || !menuKey.playlist().equals(tap.messageField(WATCH).stringField(2))) return null;
                key = menuKey;
            }
            if (menuKey != null && !key.equals(menuKey)) return null;
            final var entry = key;
            long type = PlaylistVideoType.merge(PlaylistVideoType.fromTap(tap, entry.video()),
                    PlaylistVideoType.fromMenu(menu.serializedBytes(), entry.video()));
            if (!PlaylistVideoType.eligible(type)) return null;
            bound.put(holder, new Binding(new WeakReference<>(context), source, entry));
            byte[] identified = path(bytes, m -> PlaylistDisplay.markMenu(m, entry, type), SHELF_ITEM_MENU, MENU);
            byte[] result = identified;
            var selection = PlaylistReplacement.mappings.selection(entry);
            if (selection != null) {
                var track = selection.track();
                result = path(result, m -> PlaylistDisplay.replacementMenu(m, entry, type, selection), SHELF_ITEM_MENU, MENU);
                result = path(result, old -> text(track.title()), SHELF_ITEM_TITLE);
                result = path(result, old -> text(track.subtitle()), SHELF_ITEM_SUBTITLE);
                result = path(result, old -> track.artwork().getBytes(java.nio.charset.StandardCharsets.UTF_8),
                        SHELF_ITEM_IMAGE, THUMBNAIL, THUMBNAIL_CONTENTS, 1, 1);
                if (!PlaylistReplacement.enabled() || !selection.equals(PlaylistReplacement.mappings.selection(entry)))
                    result = identified;
            }
            return bytes == result ? null : result;
        } catch (IllegalArgumentException malformed) { return null; }
    }

    private static byte[] text(String value) {
        return MenuText.newBuilder().addRuns(MenuTextRun.newBuilder().setText(value)).build().toByteArray();
    }

    static void refresh(PlaylistTagsProto.Entry entry, String target) {
        for (var holder : new ArrayList<>(bound.keySet())) {
            var b = bound.get(holder);
            if (holder == null || b == null) continue;
            if (entry != null && !entry.video().equals(b.key.video())) continue;
            if (target != null && !target.equals(PlaylistReplacement.mappings.get(b.key))) continue;
            var context = b.context.get();
            if (context != null) holder.patch_rebindPlaylistRow(context, b.row);
        }
    }
}
