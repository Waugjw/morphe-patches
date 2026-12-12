package app.morphe.extension.music.patches;

import org.json.JSONException;
import org.json.JSONObject;

import app.morphe.extension.shared.settings.StringSetting;

/** Expose the existing mapping store without persisting a second copy in settings. */
public final class ReplacementBackup extends StringSetting {
    public ReplacementBackup() {
        super("morphe_music_replacement_backup", "");
    }

    @Override public boolean isSetToDefault() {
        return PlaylistReplacement.mappings.isEmpty();
    }

    @Override public String resetToDefault() {
        // Older backups have no mapping key.
        return defaultValue;
    }

    @Override protected void writeToJSON(JSONObject json, String key) throws JSONException {
        json.put(key, PlaylistReplacement.mappings.backup());
    }

    @Override protected String readFromJSON(JSONObject json, String key) throws JSONException {
        PlaylistReplacement.mappings.restore(json.getJSONObject(key));
        return defaultValue;
    }
}
