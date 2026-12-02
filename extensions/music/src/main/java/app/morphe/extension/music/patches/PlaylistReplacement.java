package app.morphe.extension.music.patches;

import android.app.AlertDialog;
import android.app.Dialog;
import android.text.InputType;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.Toast;
import java.util.Map;
import java.util.IdentityHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import static app.morphe.extension.music.patches.EnableAudioVideoSwitchPatch.capturedQueue;

public final class PlaylistReplacement {
    public interface Row { Object patch_playlistPayload(); }
    static final PlaylistMappings mappings = new PlaylistMappings();
    private static final AtomicBoolean running = new AtomicBoolean();
    private static final AtomicBoolean changed = new AtomicBoolean();
    private static volatile Session session;
    private static final class Session {
        final String playlist;
        final Map<Object,String> attempted = new IdentityHashMap<>();
        Session(String playlist) { this.playlist = playlist; }
    }

    static boolean enabled() { return Settings.MANUAL_MUSIC_REPLACEMENT.get(); }
    private static final android.content.SharedPreferences.OnSharedPreferenceChangeListener toggleListener =
            (prefs, key) -> { if ("morphe_music_manual_replacement".equals(key)) session = null; };
    private static boolean listening;

    static synchronized void begin(String playlist) {
        if (!listening) {
            app.morphe.extension.shared.settings.Setting.preferences.preferences
                    .registerOnSharedPreferenceChangeListener(toggleListener);
            listening = true;
        }
        session = enabled() && !playlist.isEmpty() ? new Session(playlist) : null;
    }
    static boolean active(Object token) { return token == session && token != null && enabled(); }

    public static void menu(Dialog dialog, Object payload) {
        if (dialog == null || !enabled()) return;
        PlaylistTagsProto.Entry entry = PlaylistTagsProto.menuEntry(PlaylistTagsPatch.serialize(payload));
        if (entry == null) return;
        View list = dialog.findViewById(ResourceUtils.getIdIdentifier("bottom_sheet_list"));
        if (list == null || !(list.getParent() instanceof ViewGroup container)) return;
        String tag = "morphe_replace_song_action";
        View old = container.findViewWithTag(tag);
        if (old != null) container.removeView(old);
        Button button = new Button(dialog.getContext());
        button.setTag(tag);
        button.setText("Replace song");
        container.addView(button, 0);
        button.setOnClickListener(v -> {
            if (!enabled()) return;
            var context = dialog.getContext();
            dialog.dismiss();
            EditText input = new EditText(context);
            input.setSingleLine();
            input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
            input.setHint("YouTube or YouTube Music link");
            String saved;
            synchronized (mappings) { saved = mappings.get(entry); }
            if (saved != null) input.setText("https://youtu.be/" + saved);
            var builder = new AlertDialog.Builder(context).setTitle("Replace song").setView(input)
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(android.R.string.ok, null);
            if (saved != null) builder.setNeutralButton("Restore original", (d,w) -> {
                synchronized (mappings) { mappings.remove(entry); }
            });
            AlertDialog editor = builder.show();
            editor.getButton(-1).setOnClickListener(ignore -> {
                String id = ManualQueue.id(input.getText().toString());
                if (id == null) { input.setError("Invalid YouTube link"); return; }
                synchronized (mappings) {
                    if (entry.video().equals(id)) mappings.remove(entry);
                    else {
                        mappings.put(entry, id);
                        PlaylistDisplay.prepare(id);
                    }
                }
                editor.dismiss();
                Toast.makeText(context, "Saved for playlist playback", Toast.LENGTH_SHORT).show();
            });
        });
    }

    static boolean mapped(EnableAudioVideoSwitchPatch.QueueAccess queue, int index) {
        Session selected = session;
        if (!active(selected)) return false;
        synchronized (mappings) { if (mappings.isEmpty()) return false; }
        Object[] rows = queue.patch_atvItems();
        if (index < 0 || index >= rows.length || !(rows[index] instanceof Row row)) return false;
        var key = PlaylistTagsProto.entry(PlaylistTagsPatch.serialize(row.patch_playlistPayload()));
        if (key == null || !selected.playlist.equals(key.playlist())
                || !key.video().equals(queue.patch_atvVideoId(row))) return false;
        synchronized (mappings) { return mappings.containsKey(key); }
    }

    static void queueChanged() {
        Session selected = session;
        if (!active(selected)) return;
        synchronized (mappings) { if (mappings.isEmpty()) return; }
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
        for (int i = current; i < rows.length && active(selected); i++) {
            Object row = rows[i];
            if (!(row instanceof Row r) || selected.attempted.containsKey(row)) continue;
            var key = PlaylistTagsProto.entry(PlaylistTagsPatch.serialize(r.patch_playlistPayload()));
            if (key == null || !selected.playlist.equals(key.playlist())
                    || !key.video().equals(queue.patch_atvVideoId(row))) continue;
            String id;
            synchronized (mappings) { id = mappings.get(key); }
            if (id == null) continue;
            selected.attempted.put(row, id);
            try {
                ManualSongReplacement.replace(Utils.getContext(), queue, row, id, () -> {
                    synchronized (mappings) {
                        return active(selected) && id.equals(mappings.get(key));
                    }
                });
            } catch (Exception ignored) { /* Keep the source when validation fails. */ }
        }
    }
}
