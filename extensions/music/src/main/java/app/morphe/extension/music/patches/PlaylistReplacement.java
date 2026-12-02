package app.morphe.extension.music.patches;

import android.app.AlertDialog;
import android.app.Dialog;
import android.text.InputType;
import android.view.View;
import android.view.ViewGroup;
import android.graphics.drawable.Drawable;
import android.widget.LinearLayout;
import android.view.Gravity;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.CustomDialog;
import static app.morphe.extension.shared.StringRef.str;
import android.widget.EditText;
import android.widget.Toast;
import java.util.Map;
import java.util.IdentityHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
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
    private static final AtomicLong editRevision = new AtomicLong();
    private static final class Session {
        final String playlist;
        final Map<Object,String> attempted = new IdentityHashMap<>();
        Session(String playlist) { this.playlist = playlist; }
    }

    static boolean enabled() { return Settings.MANUAL_MUSIC_REPLACEMENT.get(); }
    private static final android.content.SharedPreferences.OnSharedPreferenceChangeListener toggleListener =
            (prefs, key) -> { if ("morphe_music_manual_replacement".equals(key)) {
                session = null;
                editRevision.incrementAndGet();
            } };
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

    private static final java.util.Set<String> observations = new java.util.HashSet<>();
    static synchronized void observe(String stage) {
        if (observations.add(stage))
            app.morphe.extension.shared.Logger.printInfo(() -> "Manual song replacement diagnostic: " + stage);
    }

    public static void menu(Dialog dialog, Object payload) {
        if (dialog == null || !enabled()) return;
        byte[] bytes = PlaylistTagsPatch.serialize(payload);
        PlaylistTagsProto.Entry entry = PlaylistDisplay.menuEntry(bytes);
        observe(bytes == null ? "menu payload unavailable" : entry == null
                ? "menu without verified occurrence" : "menu identity verified");
        if (entry == null) return;
        View list = dialog.findViewById(ResourceUtils.getIdIdentifier("bottom_sheet_list"));
        if (list == null || !(list.getParent() instanceof ViewGroup container)) {
            observe("menu list or container missing");
            return;
        }
        String tag = "morphe_replace_song_action";
        View old = container.findViewWithTag(tag);
        if (old != null) container.removeView(old);
        var context = container.getContext();
        var button = new LinearLayout(context);
        button.setTag(tag);
        button.setGravity(Gravity.CENTER_VERTICAL);
        button.setMinimumHeight(Dim.dp(56));
        button.setPaddingRelative(Dim.dp(24), Dim.dp8, Dim.dp(24), Dim.dp8);
        Drawable background = list.getBackground();
        Drawable.ConstantState style = background == null ? null : background.getConstantState();
        if (style != null) button.setBackground(style.newDrawable().mutate());
        else button.setBackgroundColor(ThemeUtils.getAppBackgroundColor());
        button.setForeground(context.getDrawable(
                ThemeUtils.getThemeResourceId(context, android.R.attr.selectableItemBackground)));
        var label = PlaylistTagsDialogs.createLineText(context, str("morphe_music_replace_song"), 16);
        int iconId = ResourceUtils.getDrawableIdentifier("morphe_replace_song_swap");
        Drawable icon = iconId == 0 ? null : context.getDrawable(iconId);
        if (icon != null) {
            icon.setTint(label.getCurrentTextColor());
            label.setCompoundDrawablesRelativeWithIntrinsicBounds(icon, null, null, null);
            label.setCompoundDrawablePadding(Dim.dp(24));
        }
        button.addView(label);
        container.addView(button, 0, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        button.setOnClickListener(v -> {
            if (!enabled()) return;
            long revision = editRevision.incrementAndGet();
            dialog.dismiss();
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
                editRevision.incrementAndGet();
                mappings.remove(entry);
            });
            AlertDialog editor = builder.show();
            editor.getButton(-1).setOnClickListener(ignore -> {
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
                ignore.setEnabled(false);
                boolean playing = PlaylistDisplay.playingTarget(id) != null;
                Utils.runOnBackgroundThread(() -> {
                    boolean playable = playing || PlaylistDisplay.verify(id, false) != null;
                    Utils.runOnMainThread(() -> {
                        if (!enabled() || revision != editRevision.get() || !editor.isShowing()) return;
                        if (!playable) {
                            input.setError(str("morphe_music_replace_song_unavailable"));
                            ignore.setEnabled(true);
                            new AlertDialog.Builder(context)
                                    .setMessage(str("morphe_music_replace_song_preview"))
                                    .setNegativeButton(android.R.string.cancel, null)
                                    .setPositiveButton(android.R.string.ok, (prompt, which) -> {
                                        var intent = new android.content.Intent(android.content.Intent.ACTION_VIEW,
                                                android.net.Uri.parse("https://music.youtube.com/watch?v=" + id))
                                                .setPackage(context.getPackageName());
                                        try {
                                            context.startActivity(intent);
                                            editor.dismiss();
                                        } catch (android.content.ActivityNotFoundException ex) {
                                            observe("native watch intent unavailable");
                                        }
                                    }).show();
                            return;
                        }
                        mappings.put(entry, id);
                        queueChanged();
                        editor.dismiss();
                        Toast.makeText(context, str("morphe_music_replace_song_saved"), Toast.LENGTH_SHORT).show();
                    });
                });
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
            if (!(row instanceof Row r)) continue;
            var key = PlaylistTagsProto.entry(PlaylistTagsPatch.serialize(r.patch_playlistPayload()));
            if (key == null || !selected.playlist.equals(key.playlist())
                    || !key.video().equals(queue.patch_atvVideoId(row))) continue;
            String id;
            synchronized (mappings) { id = mappings.get(key); }
            if (id == null || id.equals(selected.attempted.put(row, id))) continue;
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
