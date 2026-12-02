package app.morphe.extension.music.patches;

import android.app.AlertDialog;
import android.content.Context;
import android.preference.Preference;
import android.text.InputType;
import android.util.AttributeSet;
import android.widget.EditText;
import android.widget.Toast;

import app.morphe.extension.shared.Utils;

@SuppressWarnings({"deprecation", "unused"})
public final class ReplaceSongPreference extends Preference {
    public ReplaceSongPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
        setPersistent(false);
        setTitle("Replace song");
    }

    @Override protected void onClick() {
        var queue = EnableAudioVideoSwitchPatch.capturedQueue();
        if (queue == null || !queue.patch_atvLocal()) {
            message("Start a local queue first");
            return;
        }
        queue.patch_atvExecutor().execute(() -> {
            Object[] rows = queue.patch_atvItems();
            int start = queue.patch_atvCurrentIndex();
            if (start < 0 || start >= rows.length) {
                Utils.runOnMainThread(() -> message("Queue unavailable"));
                return;
            }
            String[] choices = new String[rows.length - start];
            for (int i = start; i < rows.length; i++)
                choices[i - start] = (i + 1) + ". " + queue.patch_atvVideoId(rows[i]) + (i == start ? " (current)" : "");
            Utils.runOnMainThread(() -> new AlertDialog.Builder(getContext()).setTitle("Replace song")
                    .setItems(choices, (dialog, which) -> edit(queue, rows[start + which])).show());
        });
    }

    private void edit(EnableAudioVideoSwitchPatch.QueueAccess queue, Object row) {
        EditText link = new EditText(getContext());
        link.setSingleLine();
        link.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        link.setHint("YouTube or YouTube Music link");
        new AlertDialog.Builder(getContext()).setTitle("Replace song").setView(link)
                .setNegativeButton(android.R.string.cancel, null)
                .setNeutralButton("Restore original", (dialog, which) -> submit(queue, row, null))
                .setPositiveButton("Replace", (dialog, which) -> {
                    String target = ManualQueue.id(link.getText().toString());
                    if (target == null) message("Invalid YouTube link");
                    else submit(queue, row, target);
                }).show();
    }

    private void submit(EnableAudioVideoSwitchPatch.QueueAccess queue, Object row, String target) {
        Utils.runOnBackgroundThread(() -> {
            try {
                String id = target == null ? ManualSongReplacement.original(queue, row) : target;
                String result = id == null ? "No previous replacement for this item"
                        : ManualSongReplacement.replace(getContext(), queue, row, id);
                Utils.runOnMainThread(() -> message(result));
            } catch (Exception failure) {
                Utils.runOnMainThread(() -> message("Replacement could not be confirmed"));
            }
        });
    }

    private void message(String text) {
        Toast.makeText(getContext(), text, Toast.LENGTH_SHORT).show();
    }
}
