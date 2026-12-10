package app.morphe.extension.music.patches;

import android.view.View;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.WeakHashMap;
import app.morphe.extension.shared.innertube.Menu.MenuText;
import app.morphe.extension.shared.innertube.Menu.MenuTextRun;
import static app.morphe.extension.music.patches.AndroidAutoBrowseResponseParser.*;
import static app.morphe.extension.music.patches.PlaylistDisplay.path;
import static app.morphe.extension.music.patches.NativePlaylistReplacement.appendBytes;
import static app.morphe.extension.music.patches.NativePlaylistReplacement.without;

/** Each native View owns its latest bind arguments, including the original wrapper if present. */
public final class PlaylistShelfBinding implements View.OnAttachStateChangeListener {
    public interface Holder {
        View patch_playlistRowRoot();
        void patch_rebindPlaylistRow(Object context, Object row);
    }
    private static final WeakHashMap<View, WeakReference<PlaylistShelfBinding>> bound = new WeakHashMap<>();
    private final Holder holder;
    private final Object context, original;
    private PlaylistTagsProto.Entry entry;
    private boolean painted;

    private PlaylistShelfBinding(Holder holder, Object context, Object original) {
        this.holder = holder;
        this.context = context;
        this.original = original;
    }

    public static byte[] bind(Holder holder, Object context, Object original, Object nativeRow) {
        View root = holder.patch_playlistRowRoot();
        var previous = bound.remove(root);
        if (previous != null) root.removeOnAttachStateChangeListener(previous.get());
        var binding = new PlaylistShelfBinding(holder, context, original);
        root.addOnAttachStateChangeListener(binding);
        bound.put(root, new WeakReference<>(binding));
        PlaylistReplacement.listenForToggle();
        var page = PlaylistMenuContext.pageOf(root);
        if (page == null || !PlaylistReplacement.enabled()) return null;
        try {
            byte[] bytes = PlaylistTagsPatch.serialize(nativeRow);
            if (bytes == null) return null;
            var row = new ProtoMessage(bytes);
            byte[] menu = row.messagePath(SHELF_ITEM_MENU, MENU).serializedBytes();
            binding.entry = PlaylistDisplay.shelfEntry(row, menu, page.patch_playlistBrowseId());
            if (binding.entry == null) return null;
            var selection = PlaylistReplacement.mappings.selection(binding.entry);
            if (selection == null) return null;
            byte[] rendered = render(bytes, binding.entry, selection);
            binding.painted = rendered != null;
            return rendered;
        } catch (IllegalArgumentException malformed) { return null; }
    }

    static byte[] render(byte[] bytes, PlaylistTagsProto.Entry entry, PlaylistMappings.Selection selection) {
        var row = new ProtoMessage(bytes);
        byte[] tap = row.messageField(SHELF_ITEM_TAP).serializedBytes();
        byte[] watch = PlaylistDisplay.replacementWatch(tap, entry, selection);
        if (watch == tap) return null;
        String title = textRuns(row.messageField(SHELF_ITEM_TITLE));
        byte[] result = path(bytes, ignored -> watch, SHELF_ITEM_TAP);
        result = path(result, command -> PlaylistDisplay.replacementWatch(command, entry, selection), 10);
        result = path(result, m -> PlaylistDisplay.withOriginalTitle(PlaylistDisplay.replacementMenu(m, entry, selection), title),
                SHELF_ITEM_MENU, MENU);
        var track = selection.track();
        result = appendBytes(without(result, SHELF_ITEM_TITLE), SHELF_ITEM_TITLE, text(track.title()));
        byte[] subtitle = text(track.subtitle());
        result = appendBytes(without(result, SHELF_ITEM_SUBTITLE),
                SHELF_ITEM_SUBTITLE, subtitle);
        byte[] thumbnails = new ProtoMessage(selection.renderer()).messageField(3).serializedBytes();
        if (thumbnails.length == 0) {
            // Older saved choices can carry the target cover only in their persisted metadata.
            byte[] url = track.artwork().getBytes(java.nio.charset.StandardCharsets.UTF_8);
            thumbnails = appendBytes(new byte[0], 1, appendBytes(new byte[0], 1, url));
        }
        byte[] imageRenderer = row.messagePath(SHELF_ITEM_IMAGE, THUMBNAIL).serializedBytes();
        imageRenderer = appendBytes(without(imageRenderer, THUMBNAIL_CONTENTS), THUMBNAIL_CONTENTS, thumbnails);
        return appendBytes(without(result, SHELF_ITEM_IMAGE), SHELF_ITEM_IMAGE,
                appendBytes(new byte[0], THUMBNAIL, imageRenderer));
    }

    private static byte[] text(String value) {
        return MenuText.newBuilder().addRuns(MenuTextRun.newBuilder().setText(value)).build().toByteArray();
    }

    private void rebind() { holder.patch_rebindPlaylistRow(context, original); }

    @Override public void onViewAttachedToWindow(View root) {
        if (painted || PlaylistReplacement.enabled() && !PlaylistReplacement.mappings.isEmpty()) {
            root.post(() -> {
                var current = bound.get(root);
                if (root.isAttachedToWindow() && current != null && current.get() == this) rebind();
            });
        }
    }
    @Override public void onViewDetachedFromWindow(View root) {}

    public static void pageReady(PlaylistMenuContext.Page page) {
        if (bound.isEmpty() || !PlaylistReplacement.enabled() || PlaylistReplacement.mappings.isEmpty()) return;
        for (var ref : new ArrayList<>(bound.values())) {
            var binding = ref.get();
            if (binding != null && PlaylistMenuContext.pageOf(binding.holder.patch_playlistRowRoot()) == page)
                binding.onViewAttachedToWindow(binding.holder.patch_playlistRowRoot());
        }
    }

    static void refresh(PlaylistTagsProto.Entry entry, String target) {
        if (target != null && (entry == null || !target.equals(PlaylistReplacement.mappings.get(entry)))) return;
        PlaylistMenuContext.refresh(entry);
        for (var ref : new ArrayList<>(bound.values())) {
            var binding = ref.get();
            if (binding == null || !binding.holder.patch_playlistRowRoot().isAttachedToWindow()) continue;
            if (entry != null && binding.entry != null && !entry.video().equals(binding.entry.video())) continue;
            binding.rebind();
        }
    }
}
