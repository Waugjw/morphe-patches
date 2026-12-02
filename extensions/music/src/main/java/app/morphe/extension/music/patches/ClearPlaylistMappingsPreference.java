package app.morphe.extension.music.patches;

import android.app.AlertDialog;
import android.content.Context;
import android.preference.Preference;
import android.util.AttributeSet;

@SuppressWarnings("deprecation")
public final class ClearPlaylistMappingsPreference extends Preference {
    public ClearPlaylistMappingsPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
        setPersistent(false);
        setTitle("Clear all song replacements");
    }
    @Override protected void onClick() {
        new AlertDialog.Builder(getContext()).setMessage("Remove all saved song replacements on this device?")
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, (d,w) -> PlaylistReplacement.mappings.clear()).show();
    }
}
