/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6279
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import static app.morphe.extension.music.patches.AndroidAutoBrowseResponseParser.*;
import static app.morphe.extension.music.patches.PlaylistDisplay.append;
import static app.morphe.extension.music.patches.PlaylistDisplay.without;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.music.patches.PlaylistTagsProto.Entry;
import app.morphe.extension.music.patches.components.SongMenuFilter;
import app.morphe.extension.music.patches.ReplacementMappings.Selection;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.innertube.Menu.MenuText;
import app.morphe.extension.shared.innertube.Menu.MenuTextRun;

/**
 * Shows replaced tracks in the playlist shelf of a playlist page (rows that are not elements).
 */
public final class PlaylistShelfBinding {
    /**
     * Row renderer of the shelf.
     */
    public interface Item {
        @Nullable
        Object patch_shelfState();

        void patch_shelfState(@Nullable Object state);

        Object patch_parseShelf(byte[] bytes);
    }

    /**
     * Adapter item that wraps a row renderer.
     */
    public interface Wrapper {
        Object patch_shelfRow();

        Object patch_wrapShelf(Object row);
    }

    /**
     * Shelf controller that converts loaded rows to adapter items.
     */
    public interface Owner {
        @Nullable
        String patch_shelfPlaylist();

        List<Object> patch_shelfSources();

        List<Object> patch_shelfItems();

        void patch_updateShelf(int position, Object row);
    }

    private static final int MENU = 66_439_850;
    private static final int RENDERER_THUMBNAILS = 3;
    private static final int ROW_SECONDARY_TAP = 10;
    private static final int ROW_STYLE = 20;
    private static final int ROW_THUMBNAIL_OVERLAYS = 17;
    // Native menu display type for an overflow button.
    private static final int ROW_MENU_DISPLAY = 13;
    private static final int ROW_CONTENT_ID = 18;
    private static final int CONTENT_VIDEO_ID = 1;
    private static final int STYLE_UNAVAILABLE = 2;

    /**
     * Rendered copy of a row, kept by the original and its copy.
     */
    private static final class State {
        final Item original;
        final Entry entry;
        final boolean unavailable;
        long version = -1;
        Object rendered;

        State(Item original, Entry entry, boolean unavailable) {
            this.original = original;
            this.entry = entry;
            this.unavailable = unavailable;
        }
    }

    private static final Map<Owner, Boolean> owners = new WeakHashMap<>();

    private PlaylistShelfBinding() {
    }

    @Nullable
    private static Item item(Object row) {
        Object nativeRow = row instanceof Wrapper wrapper ? wrapper.patch_shelfRow() : row;
        return nativeRow instanceof Item item ? item : null;
    }

    /**
     * @return The proto of a row as the server sent it, or null if it is not a row.
     */
    @Nullable
    static byte[] originalBytes(Object row) {
        Item item = item(row);
        if (item == null) return null;
        if (item.patch_shelfState() instanceof State state) return PlaylistTagsPatch.serialize(state.original);
        byte[] bytes = PlaylistTagsPatch.serialize(item);
        byte[] original = bytes == null ? null : OccurrenceReplacement.originalRow(bytes);
        return original == null ? bytes : original;
    }

    /** Context assigned by the native playlist shelf, never inferred from the player or a previous menu. */
    @Nullable
    static Entry boundEntry(Object row) {
        Item item = item(row);
        if (item == null) return null;
        if (item.patch_shelfState() instanceof State state) return state.entry;
        byte[] bytes = PlaylistTagsPatch.serialize(item);
        return bytes == null ? null : OccurrenceReplacement.rememberedSource(bytes);
    }

    @Nullable
    static Entry entry(byte[] row, String browseId) {
        return entry(row, browseId, new ProtoMessage(row).messagePath(SHELF_ITEM_MENU, MENU).serializedBytes());
    }

    @Nullable
    static Entry entry(byte[] row, String browseId, byte[] menu) {
        var proto = new ProtoMessage(row);
        byte[] rowMenu = proto.messagePath(SHELF_ITEM_MENU, MENU).serializedBytes();
        Entry tap = PlaylistTagsProto.pageRowEntry(proto.messageField(SHELF_ITEM_TAP).serializedBytes(), browseId);
        if (tap == null && unavailable(proto)) {
            tap = PlaylistTagsProto.pageRowEntry(proto.messageField(ROW_SECONDARY_TAP).serializedBytes(), browseId);
        }
        // Episode rows can open a browse page instead of a watch endpoint. The native
        // content ID still identifies the video of this row, independently of playback.
        if (ReplacementPlayback.supported()) {
            String video = proto.messagePath(ROW_CONTENT_ID, CONTENT_VIDEO_ID).utf8Text();
            if (!video.isEmpty()) {
                if (!ReplacementMappings.isVideoId(video) || tap != null && !video.equals(tap.video())) return null;
                if (tap == null && browseId != null && browseId.startsWith("VL")
                        && PlaylistTagsProto.isPlaylistId(browseId.substring(2))) {
                    tap = new Entry(browseId.substring(2), "", video);
                }
            }
        }
        if (tap == null && ReplacementPlayback.supported() && browseId != null && browseId.startsWith("VL")
                && PlaylistTagsProto.isPlaylistId(browseId.substring(2))
                && !proto.messageField(SHELF_ITEM_MENU).isEmpty()
                && proto.messagePath(ROW_CONTENT_ID, 2).isEmpty()) {
            // The native opener supplies this row and its own menu together. Some
            // rows have no Watch/content ID, but the menu header still identifies A.
            String header = SongMenuFilter.findLikeButtonVideoId(rowMenu);
            if (header == null) header = SongMenuFilter.findLikeButtonVideoId(menu);
            boolean marked = java.util.stream.Stream.of(rowMenu, menu)
                    .flatMap(bytes -> new ProtoMessage(bytes).repeatedMessageField(1).stream())
                    .anyMatch(item -> !item.messageField(66_441_155).stringField(536_870_903).isEmpty());
            if (!marked && ReplacementMappings.isVideoId(header)) {
                Entry candidate = new Entry(browseId.substring(2), "", header);
                if (PlaylistTagsProto.menuAgreesWith(row, candidate, header)
                        && PlaylistTagsProto.menuAgreesWith(menu, candidate, header)) tap = candidate;
            }
        }
        return tap == null ? null : PlaylistTagsProto.withMenuOccurrence(tap, rowMenu);
    }

    static void bindMenuEntry(Object row, Entry entry) {
        Item item = item(row);
        if (item == null || item.patch_shelfState() != null) return;
        byte[] bytes = PlaylistTagsPatch.serialize(item);
        if (bytes != null) item.patch_shelfState(new State(item, entry, unavailable(new ProtoMessage(bytes))));
    }

    private static boolean unavailable(ProtoMessage row) {
        return ReplacementPlayback.supported() && row.varintField(ROW_STYLE) == STYLE_UNAVAILABLE;
    }

    static String title(byte[] row) {
        return textRuns(new ProtoMessage(row).messageField(SHELF_ITEM_TITLE));
    }

    @Nullable
    private static State state(Item item, String playlist) {
        if (item.patch_shelfState() instanceof State state && state.entry.playlist().equals(playlist)) return state;
        byte[] bytes = PlaylistTagsPatch.serialize(item);
        Entry remembered = bytes == null ? null : OccurrenceReplacement.rememberedSource(bytes);
        if (remembered != null && !playlist.equals(remembered.playlist())) return null;
        Item originalItem = item;
        if (remembered != null) {
            bytes = OccurrenceReplacement.originalRow(bytes);
            originalItem = (Item) item.patch_parseShelf(bytes);
        }
        Entry entry = remembered != null ? remembered : bytes == null ? null : entry(bytes, "VL" + playlist);
        if (entry == null && ReplacementPlayback.supported() && ManualSongReplacementPatch.enabled()
                && bytes != null && unavailable(new ProtoMessage(bytes))
                && playlist.startsWith("PL") && PlaylistTagsProto.isPlaylistId(playlist)) {
            String occurrence = new ProtoMessage(bytes).messagePath(12, 1).utf8Text();
            if (!occurrence.trim().isEmpty() && occurrence.length() <= 256) {
                // H3 experiment: retain an explicitly missing video ID. Never use the occurrence as one.
                entry = new Entry(playlist, occurrence, "");
            }
        }
        if (entry == null) return null;
        State state = new State(originalItem, entry, unavailable(new ProtoMessage(bytes)));
        item.patch_shelfState(state);
        return state;
    }

    private static Object prepare(Object row, @Nullable String playlist) {
        Item item = item(row);
        if (item == null || playlist == null) return row;
        // A row that was never rendered needs nothing while the patch is off.
        if (!ManualSongReplacementPatch.enabled() && item.patch_shelfState() == null) return row;
        try {
            State state = state(item, playlist);
            if (state == null) return row;

            long version = ManualSongReplacementPatch.enabled() ? ReplacementMappings.version : -2;
            if (state.version != version) {
                Selection selection = ManualSongReplacementPatch.enabled()
                        ? ReplacementMappings.selection(state.entry)
                        : null;
                Object rendered = state.original;
                if (selection != null || version != -2 && state.unavailable) {
                    byte[] original = PlaylistTagsPatch.serialize(state.original);
                    byte[] bytes = selection == null ? withMenu(original, state.entry) : render(original, state.entry, selection);
                    rendered = state.original.patch_parseShelf(bytes);
                    ((Item) rendered).patch_shelfState(state);
                }
                state.rendered = rendered;
                state.version = version;
            }
            if (state.rendered == item) return row;
            return row instanceof Wrapper wrapper ? wrapper.patch_wrapShelf(state.rendered) : state.rendered;
        } catch (Exception ex) {
            Logger.printException(() -> "Could not render playlist shelf row", ex);
            return row;
        }
    }

    /** Native rebinding can still hold the tagged source row after an adapter update. */
    public static Object bindKnown(Object row) {
        Item item = item(row);
        return item != null && item.patch_shelfState() instanceof State state
                ? prepare(row, state.entry.playlist()) : row;
    }

    /**
     * Injection point.
     * Called with each batch of loaded rows, before they are added to the adapter.
     */
    public static List<Object> batch(List<Object> rows, @Nullable String playlist) {
        for (int i = 0, size = rows.size(); i < size; i++) {
            Object original = rows.get(i);
            Object rendered = prepare(original, playlist);
            if (rendered != original) rows.set(i, rendered);
        }
        if (ManualSongReplacementPatch.enabled() && Logger.isDebugEnabled()) traceUnavailableBatch(rows, playlist, "load");
        return rows;
    }

    private static void traceUnavailableBatch(List<Object> rows, String playlist, String event) {
        if (playlist == null || !PlaylistTagsProto.isPlaylistId(playlist)) return;
        try {
            int unavailable = 0, identified = 0, overflow = 0, mode = 0, actions = 0, disabled = 0;
            String unresolved = null;
            for (Object row : rows) {
                Item item = item(row);
                if (item == null) continue;
                State state = item.patch_shelfState() instanceof State s ? s : null;
                if (state != null && !state.unavailable) continue;
                byte[] bytes = PlaylistTagsPatch.serialize(item);
                if (bytes == null) continue;
                var proto = new ProtoMessage(bytes);
                if (!(state != null ? state.unavailable : unavailable(proto))) continue;
                unavailable++;
                if (state != null && !state.entry.video().isEmpty()) identified++;
                if ((state == null || state.entry.video().isEmpty()) && unresolved == null) {
                    PlaylistEntryDiagnostics.traceH3(bytes, playlist, rows);
                    unresolved = " occurrencePath=row/12/1";
                }
                boolean itemPresent = state != null && proto.messagePath(SHELF_ITEM_MENU, MENU).repeatedMessageField(1)
                        .stream().anyMatch(action -> !action.messageField(66_441_155).repeatedMessageField(536_870_903).isEmpty()
                                && state.entry.video().equals(action.messageField(66_441_155).stringField(536_870_903)));
                if (itemPresent) actions++;
                if (proto.varintField(ROW_MENU_DISPLAY) == 2) {
                    mode++;
                    if (itemPresent) overflow++;
                }
                if (unavailable(proto)) disabled++;
            }
            if (unavailable == 0) return;
            String summary = "Manual replacement batch: event=" + event + " playlist=" + playlist + " unavailable=" + unavailable
                    + " identified=" + identified + " overflowMode=" + mode + " replacementItem=" + actions
                    + " overflowPrepared=" + overflow + " stillUnavailable=" + disabled
                    + (unresolved == null ? "" : unresolved);
            Logger.printDebug(() -> summary);
        } catch (Exception ex) {
            Logger.printDebug(() -> "Manual replacement batch: diagnostic-failure", ex);
        }
    }

    /**
     * Injection point.
     * Called when a shelf is created. Rows restored from the app cache skip the batch conversion.
     */
    public static void register(Owner owner) {
        synchronized (owners) {
            owners.put(owner, Boolean.TRUE);
        }
        ManualSongReplacementPatch.listenForToggle();
        refresh(owner, null);
        if (ManualSongReplacementPatch.enabled() && Logger.isDebugEnabled()) {
            traceUnavailableBatch(owner.patch_shelfItems(), owner.patch_shelfPlaylist(), "restore");
        }
    }

    private static void refresh(Owner owner, @Nullable String source) {
        String playlist = owner.patch_shelfPlaylist();
        List<Object> sources = owner.patch_shelfSources();
        List<Object> items = owner.patch_shelfItems();
        for (int i = 0; i < items.size(); i++) {
            Object old = items.get(i);
            Item item = item(old);
            if (item == null || playlist == null) continue;
            State state;
            try {
                state = state(item, playlist);
            } catch (IllegalArgumentException ex) {
                // Native protobufs may contain fields this optional renderer does not read.
                // Registration runs on the UI thread: retain the native row, not an exception.
                Logger.printDebug(() -> "Manual replacement shelf: unsupported row playlist=" + playlist, ex);
                continue;
            }
            if (state == null || source != null && !source.equals(ReplacementMappings.key(state.entry))) continue;
            Object rendered = prepare(old, playlist);
            if (rendered == old) continue;
            // Compare by identity, as duplicate tracks are equal.
            for (int j = 0; j < sources.size(); j++) {
                if (sources.get(j) == old) sources.set(j, rendered);
            }
            owner.patch_updateShelf(i, rendered);
        }
    }

    /**
     * Shows the rows of a source track again, or of all tracks if the source is null.
     */
    static void refresh(@Nullable String source) {
        PlaylistMenuContext.refresh(source);
        List<Owner> snapshot;
        synchronized (owners) {
            snapshot = new ArrayList<>(owners.keySet());
        }
        for (Owner owner : snapshot) {
            try {
                refresh(owner, source);
            } catch (Exception ex) {
                Logger.printException(() -> "Could not refresh playlist shelf", ex);
            }
        }
    }

    private static byte[] withMenu(byte[] row, Entry source) {
        byte[] wrapper = new ProtoMessage(row).messageField(SHELF_ITEM_MENU).serializedBytes();
        byte[] menu = new ProtoMessage(wrapper).messageField(MENU).serializedBytes();
        menu = PlaylistDisplay.unavailableMenu(menu, source, title(row));
        byte[] result = append(without(row, SHELF_ITEM_MENU, ROW_MENU_DISPLAY), SHELF_ITEM_MENU,
                append(without(wrapper, MENU), MENU, menu));
        // Both native adapters otherwise pass null to the overflow binder, even
        // when the row contains a nonempty menu. Keep the unavailable style/tap.
        return appendMenuDisplay(result);
    }

    private static byte[] appendMenuDisplay(byte[] row) {
        try {
            var bytes = new java.io.ByteArrayOutputStream();
            bytes.write(row);
            var output = com.google.protobuf.CodedOutputStream.newInstance(bytes);
            output.writeUInt32(ROW_MENU_DISPLAY, 2);
            output.flush();
            return bytes.toByteArray();
        } catch (java.io.IOException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static byte[] render(byte[] row, Entry source, Selection selection) {
        var original = new ProtoMessage(row);
        byte[] result = PlaylistDisplay.path(row,
                menu -> PlaylistDisplay.replacementMenu(menu, source, selection), SHELF_ITEM_MENU, MENU);

        if (unavailable(original)) {
            result = withMenu(result, source);
            byte[] tap = original.messageField(SHELF_ITEM_TAP).serializedBytes();
            Entry primary = PlaylistTagsProto.pageRowEntry(tap, "VL" + source.playlist());
            if (primary == null || !primary.sameTrack(source)) {
                tap = original.messageField(ROW_SECONDARY_TAP).serializedBytes();
            }
            if (source.video().isEmpty()) {
                tap = OccurrenceReplacement.navigation(selection.renderer(), source);
                result = append(without(result, ROW_SECONDARY_TAP, ROW_CONTENT_ID), ROW_SECONDARY_TAP, tap);
                result = append(result, ROW_CONTENT_ID, append(new byte[0], CONTENT_VIDEO_ID,
                        PlaylistDisplay.utf8(selection.target())));
                // Keep occurrence/voting provenance, never A's Like-entity reference.
                byte[] provenance = without(new ProtoMessage(result).messageField(12).serializedBytes(), 6);
                result = append(without(result, 12), 12, provenance);
            }
            // Native binders render field 17 independently of the unavailable style.
            // Its source overlays must not decorate or disable the validated target.
            result = append(without(result, ROW_STYLE, ROW_THUMBNAIL_OVERLAYS, SHELF_ITEM_TAP), SHELF_ITEM_TAP, tap);
        }
        var track = selection.track();
        result = append(without(result, SHELF_ITEM_TITLE), SHELF_ITEM_TITLE, text(track.title()));
        result = append(without(result, SHELF_ITEM_SUBTITLE), SHELF_ITEM_SUBTITLE, text(track.subtitle()));

        byte[] thumbnails = new ProtoMessage(selection.renderer()).messageField(RENDERER_THUMBNAILS).serializedBytes();
        byte[] image = unavailable(original) ? new byte[0]
                : original.messagePath(SHELF_ITEM_IMAGE, THUMBNAIL).serializedBytes();
        image = append(without(image, THUMBNAIL_CONTENTS), THUMBNAIL_CONTENTS, thumbnails);
        result = append(without(result, SHELF_ITEM_IMAGE), SHELF_ITEM_IMAGE, append(new byte[0], THUMBNAIL, image));
        return source.video().isEmpty() ? OccurrenceReplacement.rememberRow(result, row, source) : result;
    }

    private static byte[] text(String value) {
        return MenuText.newBuilder().addRuns(MenuTextRun.newBuilder().setText(value)).build().toByteArray();
    }
}
