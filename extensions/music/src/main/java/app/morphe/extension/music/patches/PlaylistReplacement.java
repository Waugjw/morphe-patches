package app.morphe.extension.music.patches;

import android.app.AlertDialog;
import android.text.InputType;
import app.morphe.extension.shared.ui.CustomDialog;
import static app.morphe.extension.shared.StringRef.str;
import android.widget.EditText;
import java.util.Map;
import java.util.IdentityHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Utils;
import static app.morphe.extension.music.patches.EnableAudioVideoSwitchPatch.capturedQueue;

public final class PlaylistReplacement {
    public interface Row { Object patch_playlistPayload(); }
    static final PlaylistMappings mappings = new PlaylistMappings();
    private static final AtomicBoolean running = new AtomicBoolean();
    private static final AtomicBoolean changed = new AtomicBoolean();
    private static volatile Session session;
    private static final int LOOK_AHEAD = 4;
    static final AtomicLong editRevision = new AtomicLong();
    private static final class Session {
        final String playlist;
        volatile boolean applied;
        final Map<Object,String> attempted = new IdentityHashMap<>();
        Session(String playlist) { this.playlist = playlist; }
    }

    static boolean enabled() { return Settings.MANUAL_MUSIC_REPLACEMENT.get(); }
    private static final android.content.SharedPreferences.OnSharedPreferenceChangeListener toggleListener =
            (prefs, key) -> { if ("morphe_music_manual_replacement".equals(key)) {
                session = null;
                Utils.runOnMainThread(() -> PlaylistShelfBinding.refresh(null, null));
                editRevision.incrementAndGet();
            } };
    private static boolean listening;

    static synchronized void begin(String playlist) {
        listenForToggle();
        session = enabled() && PlaylistTagsProto.isPlaylistId(playlist) ? new Session(playlist) : null;
    }
    static boolean active(Object token) { return token == session && token != null && enabled(); }

    private static final java.util.Set<String> observations = new java.util.HashSet<>();
    static synchronized void observe(String stage) {
        if (observations.add(stage))
            app.morphe.extension.shared.Logger.printInfo(() -> "Manual song replacement diagnostic: " + stage);
    }

    static synchronized void listenForToggle() {
        if (!listening) {
            app.morphe.extension.shared.settings.Setting.preferences.preferences
                    .registerOnSharedPreferenceChangeListener(toggleListener);
            listening = true;
        }
    }

    private static String menuToken;
    private static PlaylistTagsProto.Entry menuSource;
    private static boolean menuRestoreOnly;

    public static byte[] menuItem(Object menu) {
        menuToken = null;
        menuSource = null;
        if (!enabled()) return null;
        listenForToggle();
        byte[] payload = PlaylistTagsPatch.serialize(menu);
        var entry = PlaylistDisplay.menuEntry(payload);
        if (entry == null) {
            observe("menu without verified occurrence");
            return null;
        }
        long type = PlaylistDisplay.menuType(payload, entry);
        menuRestoreOnly = !PlaylistVideoType.eligible(type);
        // An unknown type can recover an existing choice, but never create one.
        if (menuRestoreOnly && (type != PlaylistVideoType.UNKNOWN || mappings.get(entry) == null)) return null;
        menuToken = java.util.UUID.randomUUID().toString();
        menuSource = entry;
        var nav = app.morphe.extension.shared.innertube.Menu.MenuNavigationItemRenderer.newBuilder()
                .setText(app.morphe.extension.shared.innertube.Menu.MenuText.newBuilder().addRuns(
                        app.morphe.extension.shared.innertube.Menu.MenuTextRun.newBuilder()
                                .setText(str("morphe_music_replace_song"))))
                .setIcon(app.morphe.extension.shared.innertube.Menu.MenuIcon.newBuilder().setIconType(18))
                .setMorpheReplacementToken(menuToken);
        return app.morphe.extension.shared.innertube.Menu.MenuItem.newBuilder()
                .setMenuNavigationItemRenderer(nav).build().toByteArray();
    }

    public static java.util.List<?> insertItem(java.util.List<?> items, Object newItem) {
        try {
            for (int i = 0; i < items.size(); i++) {
                byte[] bytes = PlaylistTagsPatch.serialize(items.get(i));
                if (bytes == null) continue;
                var row = new ProtoMessage(bytes);
                for (int renderer : new int[]{66441108, 66441155}) {
                    if (row.messagePath(renderer, 3, 163162354).varintField(2) != 2) continue;
                    var result = new java.util.ArrayList<Object>(items);
                    result.add(i + 1, newItem);
                    return result;
                }
            }
        } catch (IllegalArgumentException ex) {
            observe("unrecognized queue menu item");
        }
        return items;
    }

    public static void menuClick(Object item) {
        if (!enabled() || menuToken == null) return;
        byte[] bytes = PlaylistTagsPatch.serialize(item);
        if (bytes == null) return;
        try {
            if (!menuToken.equals(new ProtoMessage(bytes).messageField(66441155).stringField(536870880))) return;
        } catch (IllegalArgumentException malformed) { return; }
        var entry = menuSource;
        boolean restoreOnly = menuRestoreOnly;
        menuToken = null;
        var context = Utils.getActivity();
        if (context == null || entry == null) return;
        long revision = editRevision.incrementAndGet();
        if (restoreOnly) {
            new AlertDialog.Builder(context).setTitle(str("morphe_music_replace_song_restore"))
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(android.R.string.ok, (dialog, which) -> {
                        if (enabled() && revision == editRevision.get()) mappings.remove(entry);
                    }).show();
            return;
        }
        EditText input = CustomDialog.createEditText(context);
        input.setSingleLine();
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        input.setHint(str("morphe_music_replace_song_link"));
        String saved;
        synchronized (mappings) { saved = mappings.get(entry); }
        if (saved != null) input.setText("https://youtu.be/" + saved);
        var builder = new AlertDialog.Builder(context).setTitle(str("morphe_music_replace_song")).setView(input)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, null);
        if (saved != null) builder.setNeutralButton(str("morphe_music_replace_song_restore"), (d,w) -> {
            if (enabled() && editRevision.compareAndSet(revision, revision + 1)) mappings.remove(entry);
        });
        AlertDialog editor = builder.show();
        editor.getButton(-1).setOnClickListener(ignore -> {
            if (!enabled() || revision != editRevision.get()) { editor.dismiss(); return; }
            String id = ManualQueue.id(input.getText().toString());
            if (id == null) {
                input.setError(str("morphe_music_replace_song_invalid_link"));
                return;
            }
            if (entry.video().equals(id)) {
                mappings.remove(entry);
                editor.dismiss();
                return;
            }
            new AlertDialog.Builder(context).setMessage(str("morphe_music_replace_song_preview"))
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(android.R.string.ok, (prompt, which) -> {
                        if (!enabled() || revision != editRevision.get()) return;
                        var intent = new android.content.Intent(android.content.Intent.ACTION_VIEW,
                                android.net.Uri.parse("https://music.youtube.com/watch?v=" + id))
                                .setPackage(context.getPackageName());
                        try {
                            context.startActivity(intent);
                            ReplacementPreview.start(entry, id, revision);
                            editor.dismiss();
                        } catch (android.content.ActivityNotFoundException ex) {
                            input.setError(str("morphe_music_replace_song_unavailable"));
                        }
                    }).show();
        });
    }

    /** A native replacement is protected even before the fallback session sees it. */
    static boolean mapped(EnableAudioVideoSwitchPatch.QueueAccess queue, int index) {
        if (!enabled() || !queue.patch_atvLocal()) return false;
        Object[] rows = queue.patch_atvItems();
        if (index < 0 || index >= rows.length || !(rows[index] instanceof Row row)) return false;
        byte[] payload = PlaylistTagsPatch.serialize(row.patch_playlistPayload());
        var original = NativePlaylistReplacement.sourceOf(payload);
        if (original != null) return true;
        Session selected = session;
        if (!active(selected) || mappings.isEmpty()) return false;
        var key = PlaylistTagsProto.entry(payload);
        if (key == null || !selected.playlist.equals(key.playlist())
                || !key.video().equals(queue.patch_atvVideoId(row))) return false;
        return PlaylistVideoType.eligible(PlaylistVideoType.fromRow(payload, key.video()))
                && mappings.activeTarget(key) != null;
    }

    static void queueChanged() {
        Session selected = session;
        if (!active(selected)) return;
        synchronized (mappings) { if (mappings.isEmpty() && !selected.applied) return; }
        changed.set(true);
        if (!running.compareAndSet(false, true)) return;
        Utils.runOnBackgroundThread(() -> {
            try {
                do {
                    changed.set(false);
                    scan(session);
                } while (changed.get());
            } finally {
                running.set(false);
                if (changed.get()) queueChanged();
            }
        });
    }

    private static void scan(Session selected) {
        var queue = capturedQueue();
        if (!active(selected) || queue == null || !queue.patch_atvLocal()) return;
        AutoSongVersionPatch.listenToQueue(queue);
        Object[] rows = queue.patch_atvItems();
        int current = queue.patch_atvCurrentIndex();
        if (current < 0 || current >= rows.length) return;
        // Native rendering handles the full loaded panel. Only repair the playing and next few rows.
        var live = java.util.Collections.newSetFromMap(new IdentityHashMap<Object, Boolean>());
        java.util.Collections.addAll(live, rows);
        selected.attempted.keySet().removeIf(row -> !live.contains(row));
        for (int i = current; i < Math.min(rows.length, current + LOOK_AHEAD + 1) && active(selected); i++) {
            Object row = rows[i];
            if (!(row instanceof Row r)) continue;
            var previous = ManualSongReplacement.replacedEntry(queue, row);
            byte[] payload = PlaylistTagsPatch.serialize(r.patch_playlistPayload());
            if (previous == null) previous = NativePlaylistReplacement.sourceOf(payload);
            final var key = previous != null ? previous : PlaylistTagsProto.entry(payload);
            if (key == null || !selected.playlist.equals(key.playlist())) continue;
            String currentId = queue.patch_atvVideoId(row);
            if (previous == null && !key.video().equals(currentId)) continue;
            if (previous == null && !PlaylistVideoType.eligible(PlaylistVideoType.fromRow(payload, key.video()))) continue;
            if (previous != null) selected.applied = true;
            String choice = mappings.activeTarget(key);
            String id = choice == null ? key.video() : choice;
            if (id.equals(currentId)) { selected.attempted.remove(row); continue; }
            if (id.equals(selected.attempted.put(row, id))) continue;
            try {
                selected.applied = true;
                String result = ManualSongReplacement.replace(Utils.getContext(), queue, row, id,
                        () -> active(selected) && java.util.Objects.equals(choice, mappings.activeTarget(key)));
                // Re-read after a mutation instead of operating on a stale queue snapshot.
                if ("Song replaced".equals(result)) changed.set(true);
                return;
            } catch (Exception ignored) { /* Keep the source when validation fails. */ }
        }
    }
}
