/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6279
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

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
        return ReplacementMappings.isEmpty();
    }

    @Override public String resetToDefault() {
        // Older backups have no mapping key.
        return defaultValue;
    }

    @Override protected void writeToJSON(JSONObject json, String key) throws JSONException {
        json.put(key, ReplacementMappings.backup());
    }

    @Override protected String readFromJSON(JSONObject json, String key) throws JSONException {
        ReplacementMappings.restore(json.getJSONObject(key));
        return defaultValue;
    }
}
