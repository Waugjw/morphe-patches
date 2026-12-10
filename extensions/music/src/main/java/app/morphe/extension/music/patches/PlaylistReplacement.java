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
import app.morphe.extension.shared.Logger;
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
        final Map<Object, String> attempted = new IdentityHashMap<>();
        volatile long attemptVersion = -1;
        Session(String playlist) {
            this.playlist = playlist;
            // Native WatchNext may already contain B before the fallback scanner sees it.
            applied = !mappings.isEmpty();
        }
    }

    static boolean enabled() { return Settings.MANUAL_MUSIC_REPLACEMENT.get(); }
    private static final android.content.SharedPreferences.OnSharedPreferenceChangeListener toggleListener =
            (prefs, key) -> { if ("morphe_music_manual_replacement".equals(key)) {
                editRevision.incrementAndGet();
                ReplacementPreview.cancel();
                Session selected = session;
                if (selected != null) selected.attemptVersion = -1;
                Utils.runOnMainThread(() -> {
                    PlaylistShelfBinding.refresh(null, null);
                    queueChanged();
                });
            } };
    private static boolean listening;

    static synchronized void begin(String playlist) {
        listenForToggle();
        session = enabled() && PlaylistTagsProto.isPlaylistId(playlist) ? new Session(playlist) : null;
    }
    static boolean active(Object token) {
        Session selected = session;
        return token != null && token == selected && (enabled() || selected.applied);
    }

    static synchronized void listenForToggle() {
        if (!listening) {
            app.morphe.extension.shared.settings.Setting.preferences.preferences
                    .registerOnSharedPreferenceChangeListener(toggleListener);
            listening = true;
        }
    }

    private record MenuAction(PlaylistTagsProto.Entry entry) {}
    private static final Map<String, MenuAction> menuActions = new java.util.LinkedHashMap<>();
    private static final int MENU_ACTION_TOKEN = 536_870_880;

    public static byte[] menuItem(Object menu) {
        if (!enabled()) return null;
        listenForToggle();
        return menuItemForPayload(PlaylistTagsPatch.serialize(menu), str("morphe_music_replace_song"));
    }

    /** Only a command originating from a native row on its own live playlist page may add this item. */
    static byte[] menuItemForPayload(byte[] payload, String title) {
        var entry = PlaylistDisplay.playlistMenuEntry(payload);
        Logger.printInfo(() -> "Manual replacement menu: entry=" + entry
                + " " + PlaylistDisplay.menuDiagnostic(payload) + " recognized=" + (entry != null));
        if (entry == null) return null;
        String menuToken = java.util.UUID.randomUUID().toString();
        synchronized (menuActions) {
            menuActions.put(menuToken, new MenuAction(entry));
            if (menuActions.size() > 8) menuActions.remove(menuActions.keySet().iterator().next());
        }
        var nav = app.morphe.extension.shared.innertube.Menu.MenuNavigationItemRenderer.newBuilder()
                .setText(app.morphe.extension.shared.innertube.Menu.MenuText.newBuilder().addRuns(
                        app.morphe.extension.shared.innertube.Menu.MenuTextRun.newBuilder()
                                .setText(title)))
                .setIcon(app.morphe.extension.shared.innertube.Menu.MenuIcon.newBuilder().setIconType(18))
                .setMorpheReplacementToken(menuToken);
        return app.morphe.extension.shared.innertube.Menu.MenuItem.newBuilder()
                .setMenuNavigationItemRenderer(nav).build().toByteArray();
    }

    public static java.util.List<?> insertItem(java.util.List<?> items, Object newItem) {
        try {
            int anchor = items.size();
            for (int i = 0; i < items.size(); i++) {
                byte[] bytes = PlaylistTagsPatch.serialize(items.get(i));
                if (bytes == null) continue;
                var row = new ProtoMessage(bytes);
                if (!row.messageField(66_441_155).stringField(MENU_ACTION_TOKEN).isEmpty()) {
                    Logger.printInfo(() -> "Manual replacement menu: insert=already-present");
                    return items;
                }
                if (anchor == items.size() && PlaylistDisplay.isAddToQueue(row)) anchor = i + 1;
            }
            var result = new java.util.ArrayList<Object>(items);
            result.add(anchor, newItem);
            final int index = anchor;
            Logger.printInfo(() -> "Manual replacement menu: inserted=" + index);
            return result;
        } catch (IllegalArgumentException malformed) {
            Logger.printInfo(() -> "Manual replacement menu: insert=malformed");
            return items;
        }
    }

    public static void menuClick(Object item) {
        if (!enabled()) return;
        synchronized (menuActions) {
            if (menuActions.isEmpty()) return;
        }
        byte[] bytes = PlaylistTagsPatch.serialize(item);
        if (bytes == null) return;
        MenuAction action;
        try {
            String token = new ProtoMessage(bytes).messageField(66_441_155).stringField(MENU_ACTION_TOKEN);
            if (token.isEmpty()) return;
            synchronized (menuActions) {
                action = menuActions.remove(token);
            }
        } catch (IllegalArgumentException malformed) {
            return;
        }
        var context = Utils.getActivity();
        if (context == null || action == null || context.isFinishing() || context.isDestroyed()) return;
        var entry = action.entry();
        long revision = editRevision.incrementAndGet();
        EditText input = CustomDialog.createEditText(context);
        input.setSingleLine();
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        input.setHint(str("morphe_music_replace_song_link"));
        input.addTextChangedListener(new android.text.TextWatcher() {
            private String last;
            public void beforeTextChanged(CharSequence text, int start, int count, int after) {}
            public void onTextChanged(CharSequence text, int start, int before, int count) {}
            public void afterTextChanged(android.text.Editable text) {
                String target = ManualQueue.id(text.toString());
                if (target != null && !target.equals(last)) {
                    last = target;
                    Logger.printInfo(() -> "Manual replacement paste: source=" + entry + " target=" + target);
                }
            }
        });
        String saved = entry == null ? null : mappings.get(entry);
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
            if (entry == null) {
                input.setError(str("morphe_music_replace_song_source_unavailable"));
                Logger.printInfo(() -> "Manual replacement confirm: result=unresolved-source");
                return;
            }
            String id = ManualQueue.id(input.getText().toString());
            Logger.printInfo(() -> "Manual replacement link: source=" + entry.video() + " target=" + id);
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
                            ReplacementPreview.start(entry, id, revision);
                            context.startActivity(intent);
                            editor.dismiss();
                        } catch (android.content.ActivityNotFoundException ex) {
                            ReplacementPreview.cancel();
                            input.setError(str("morphe_music_replace_song_unavailable"));
                        }
                    }).show();
        });
    }

    /** A native replacement is protected even before the fallback session sees it. */
    static boolean mapped(EnableAudioVideoSwitchPatch.QueueAccess queue, int index) {
        if (ReplacementPreview.verifying()) return true;
        if (!enabled() || !queue.patch_atvLocal()) return false;
        Object[] rows = queue.patch_atvItems();
        if (rows == null || index < 0 || index >= rows.length || !(rows[index] instanceof Row row)) return false;
        byte[] payload = PlaylistTagsPatch.serialize(row.patch_playlistPayload());
        var original = NativePlaylistReplacement.sourceOf(payload);
        if (original != null) return true;
        Session selected = session;
        if (!active(selected) || mappings.isEmpty()) return false;
        var key = PlaylistTagsProto.entry(payload);
        if (key == null || !selected.playlist.equals(key.playlist())
                || !key.video().equals(queue.patch_atvVideoId(row))) return false;
        return mappings.activeTarget(key) != null;
    }

    static void queueChanged() {
        Session selected = session;
        if (!active(selected)) return;
        if (mappings.isEmpty() && !selected.applied) return;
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
        if (!active(selected) || queue == null || !queue.patch_atvLocal() || ReplacementPreview.verifying()) return;
        AutoSongVersionPatch.listenToQueue(queue);
        Object[] rows = queue.patch_atvItems();
        int current = queue.patch_atvCurrentIndex();
        if (rows == null || current < 0 || current >= rows.length) return;
        // Native rendering handles the full loaded panel. Only repair the playing and next few rows.
        long version = mappings.version;
        if (selected.attemptVersion != version) {
            selected.attempted.clear();
            selected.attemptVersion = version;
        }
        for (int i = current; i < Math.min(rows.length, current + LOOK_AHEAD + 1) && active(selected); i++) {
            Object row = rows[i];
            var previous = ManualSongReplacement.replacedEntry(queue, row);
            byte[] payload = row instanceof Row nativeRow
                    ? PlaylistTagsPatch.serialize(nativeRow.patch_playlistPayload()) : null;
            if (previous == null) previous = NativePlaylistReplacement.sourceOf(payload);
            final var key = previous != null ? previous : PlaylistTagsProto.entry(payload);
            if (key == null || !selected.playlist.equals(key.playlist()) || !enabled() && previous == null) continue;
            String currentId = queue.patch_atvVideoId(row);
            if (previous == null && !key.video().equals(currentId)) continue;
            if (previous != null) selected.applied = true;
            String choice = enabled() ? mappings.activeTarget(key) : null;
            String id = choice == null ? key.video() : choice;
            if (id.equals(currentId)) { selected.attempted.remove(row); continue; }
            if (id.equals(selected.attempted.get(row))) continue;
            if (selected.attempted.size() >= 32) selected.attempted.remove(selected.attempted.keySet().iterator().next());
            selected.attempted.put(row, id);
            try {
                selected.applied = true;
                String result = ManualSongReplacement.replace(Utils.getContext(), queue, row, id,
                        () -> active(selected) && java.util.Objects.equals(choice, enabled() ? mappings.activeTarget(key) : null));
                // Re-read after a mutation instead of operating on a stale queue snapshot.
                if ("Song replaced".equals(result)) changed.set(true);
                return;
            } catch (Exception ignored) { /* Keep the source when validation fails. */ }
        }
    }
}
