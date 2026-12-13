/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6279
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.Nullable;

import java.net.URI;
import org.json.JSONObject;
import org.json.JSONException;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

/**
 * Saved song replacements of this device. Each source video ID maps to the queue renderer
 * of its replacement, which holds everything needed to show and play the replacement.
 */
final class ReplacementMappings {
    private static final String PREFERENCES_NAME = "morphe_music_song_replacements";
    private static final String LEGACY_PREFERENCES_NAME = "morphe_manual_song_global_mappings";
    private static final String LEGACY_MIGRATED = "legacy_global_migrated";
    private static final Pattern VIDEO_ID = Pattern.compile("[A-Za-z0-9_-]{11}");
    private static final int MAX_RENDERER_BYTES = 128 * 1024;
    private static final int MAX_ARTWORK_WIDTH = 512;

    // Fields of the queue renderer (PlaylistPanelVideoRenderer).
    private static final int RENDERER_TITLE = 1;
    private static final int RENDERER_SHORT_BYLINE = 2;
    private static final int RENDERER_THUMBNAILS = 3;
    private static final int RENDERER_LENGTH = 4;
    private static final int RENDERER_NAVIGATION = 7;
    private static final int RENDERER_VIDEO_ID = 10;
    private static final int RENDERER_LONG_BYLINE = 12;
    private static final int RENDERER_MENU = 19;
    private static final int MENU_RENDERER = 66_439_850;
    private static final int WATCH_ENDPOINT = 48_687_757;
    private static final int THUMBNAIL_URL = 1;
    private static final int THUMBNAIL_WIDTH = 2;

    record Track(String title, String artist, String artwork, long seconds) {
        String subtitle() {
            long remainder = seconds % 60;
            return artist + " • " + seconds / 60 + (remainder < 10 ? ":0" : ":") + remainder;
        }
    }

    record Selection(String target, Track track, byte[] renderer) {}

    @Nullable
    private static SharedPreferences preferences;
    private static final Map<String, Selection> selections = new HashMap<>();

    /**
     * Changes on every save, restore and clear, so cached renders know they are outdated.
     */
    static volatile long version;

    private ReplacementMappings() {
    }

    static boolean isVideoId(@Nullable String id) {
        return id != null && VIDEO_ID.matcher(id).matches();
    }

    static boolean isSourceKey(String key) {
        return isVideoId(key) || OccurrenceReplacement.source(key) != null;
    }

    static synchronized String key(PlaylistTagsProto.Entry entry) {
        String scoped = OccurrenceReplacement.key(entry.playlist(), entry.occurrence());
        return entry.video().isEmpty() || ReplacementPlayback.supported() && !scoped.isEmpty()
                && load() && selections.containsKey(scoped) ? scoped : entry.video();
    }

    static Selection selection(PlaylistTagsProto.Entry entry) {
        return selection(key(entry));
    }

    static String target(PlaylistTagsProto.Entry entry) {
        Selection selection = selection(entry);
        return selection == null ? null : selection.target();
    }

    static boolean scoped(PlaylistTagsProto.Entry entry) {
        return OccurrenceReplacement.source(key(entry)) != null;
    }

    private static boolean load() {
        if (preferences != null) return true;
        Context context = Utils.getContext();
        if (context == null) return false;
        preferences = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE);
        for (var saved : preferences.getAll().entrySet()) {
            if (!(saved.getValue() instanceof String encoded)) continue;
            try {
                Selection selection = selection(saved.getKey(), Base64.getDecoder().decode(encoded));
                if (selection != null) selections.put(saved.getKey(), selection);
            } catch (IllegalArgumentException ex) {
                Logger.printException(() -> "Invalid saved song replacement: " + saved.getKey(), ex);
            }
        }
        migrateLegacy(context);
        return true;
    }

    /** Copy complete legacy records once; keep the old store and prefer newer choices. */
    private static void migrateLegacy(Context context) {
        if (preferences.getBoolean(LEGACY_MIGRATED, false)) return;
        var saved = context.getSharedPreferences(LEGACY_PREFERENCES_NAME, Context.MODE_PRIVATE).getAll();
        var imported = new HashMap<String, Selection>();
        var editor = preferences.edit();
        for (var record : saved.entrySet()) {
            String source = record.getKey();
            if (!isVideoId(source) || preferences.contains(source)
                    || !(record.getValue() instanceof String target) || !isVideoId(target)
                    || source.equals(target) || !(saved.get("native." + source) instanceof String encoded)
                    || encoded.length() > (MAX_RENDERER_BYTES + 2) / 3 * 4) continue;
            try {
                Selection selection = selection(source, Base64.getDecoder().decode(encoded));
                if (selection == null || !target.equals(selection.target())) continue;
                editor.putString(source, encoded);
                imported.put(source, selection);
            } catch (IllegalArgumentException ex) {
                Logger.printDebug(() -> "Skipping invalid legacy song replacement: " + source);
            }
        }
        // Entries and completion flag share one atomic preference update. Never delete legacy data.
        editor.putBoolean(LEGACY_MIGRATED, true).apply();
        selections.putAll(imported);
        if (!imported.isEmpty()) version++;
    }

    static synchronized boolean isEmpty() {
        return !load() || selections.isEmpty();
    }

    @Nullable
    static synchronized Selection selection(String source) {
        return load() ? selections.get(source) : null;
    }

    @Nullable
    static String target(String source) {
        Selection selection = selection(source);
        return selection == null ? null : selection.target();
    }

    /**
     * @return If the renderer is a valid replacement and was saved.
     */
    static synchronized boolean put(String source, String target, @Nullable byte[] renderer) {
        if (!load() || renderer == null || source.equals(target)) return false;
        Selection selection = selection(source, renderer);
        if (selection == null || !selection.target().equals(target)) return false;

        preferences.edit().putString(source, Base64.getEncoder().encodeToString(renderer)).apply();
        selections.put(source, selection);
        changed(source);
        return true;
    }

    static synchronized void remove(String source) {
        if (!load()) return;
        preferences.edit().remove(source).apply();
        selections.remove(source);
        changed(source);
    }

    static synchronized void clear() {
        if (!load()) return;
        preferences.edit().clear().putBoolean(LEGACY_MIGRATED, true).apply();
        selections.clear();
        changed(null);
    }

    private static void changed(@Nullable String source) {
        version++;
        ManualSongReplacementPatch.queueChanged();
        Utils.runOnMainThread(() -> PlaylistShelfBinding.refresh(source));
    }

    static synchronized JSONObject backup() throws JSONException {
        load();
        var songs = new JSONObject();
        for (var saved : selections.entrySet()) {
            songs.put(saved.getKey(), Base64.getEncoder().encodeToString(saved.getValue().renderer()));
        }
        return new JSONObject().put("version", 3).put("replacements", songs);
    }

    static synchronized void restore(JSONObject backup) throws JSONException {
        final int format = backup.getInt("version");
        if (format != 1 && format != 2 && format != 3) throw new JSONException("Unsupported replacement backup version");
        var songs = backup.getJSONObject(format == 1 ? "songs" : "replacements");
        var imported = new HashMap<String, Selection>();
        for (var keys = songs.keys(); keys.hasNext();) {
            String source = keys.next();
            try {
                String encoded = format == 1 ? songs.getJSONObject(source).getString("renderer") : songs.getString(source);
                if (encoded.length() > (MAX_RENDERER_BYTES + 2) / 3 * 4)
                    throw new IllegalArgumentException("Renderer too large");
                Selection selection = selection(source, Base64.getDecoder().decode(encoded));
                if (selection == null || format == 1 && !selection.target().equals(songs.getJSONObject(source).getString("target")))
                    throw new IllegalArgumentException("Invalid renderer");
                imported.put(source, selection);
            } catch (IllegalArgumentException ex) {
                throw new JSONException("Invalid replacement: " + source);
            }
        }
        if (!load()) throw new JSONException("Replacement storage unavailable");
        var editor = preferences.edit();
        boolean changed = false;
        for (var saved : imported.entrySet()) {
            Selection current = selections.get(saved.getKey());
            if (current != null && java.util.Arrays.equals(current.renderer(), saved.getValue().renderer())) continue;
            editor.putString(saved.getKey(), Base64.getEncoder().encodeToString(saved.getValue().renderer()));
            selections.put(saved.getKey(), saved.getValue());
            changed = true;
        }
        if (changed) {
            editor.apply();
            changed(null);
        }
    }

    /**
     * @return The replacement held by a queue renderer, or null if the renderer is incomplete.
     */
    @Nullable
    private static Selection selection(String source, byte[] renderer) {
        if (!isSourceKey(source) || renderer.length > MAX_RENDERER_BYTES) return null;
        try {
            var row = new ProtoMessage(renderer);
            String target = row.stringField(RENDERER_VIDEO_ID);
            if (!isVideoId(target) || source.equals(target)
                    || !target.equals(row.messagePath(RENDERER_NAVIGATION, WATCH_ENDPOINT).stringField(1))
                    || row.messagePath(RENDERER_MENU, MENU_RENDERER).isEmpty()) return null;

            Track track = track(row);
            return track == null ? null : new Selection(target, track, renderer);
        } catch (IllegalArgumentException ex) {
            Logger.printDebug(() -> "Invalid replacement renderer", ex);
            return null;
        }
    }

    @Nullable
    private static Track track(ProtoMessage row) {
        long seconds = seconds(text(row.messageField(RENDERER_LENGTH)));
        var byline = row.messageField(RENDERER_LONG_BYLINE);
        if (byline.isEmpty()) byline = row.messageField(RENDERER_SHORT_BYLINE);
        // The short byline can end with a bullet and the duration.
        String artist = text(byline).split(" • ", 2)[0].trim();
        String title = text(row.messageField(RENDERER_TITLE));

        String artwork = "";
        long width = 0;
        for (var image : row.messageField(RENDERER_THUMBNAILS).repeatedMessageField(1)) {
            String url = image.stringField(THUMBNAIL_URL);
            long imageWidth = image.varintField(THUMBNAIL_WIDTH);
            if (isHttps(url) && (artwork.isEmpty() || imageWidth > width && imageWidth <= MAX_ARTWORK_WIDTH)) {
                artwork = url;
                width = imageWidth;
            }
        }

        return seconds <= 0 || title.isBlank() || artist.isBlank() || artwork.isEmpty()
                ? null : new Track(title, artist, artwork, seconds);
    }

    private static String text(ProtoMessage text) {
        String runs = AndroidAutoBrowseResponseParser.textRuns(text);
        // Accessibility label, used by some renderers instead of runs.
        return runs.isEmpty() ? text.stringField(4) : runs;
    }

    /**
     * @return Seconds of a duration such as 3:05 or 1:02:03, or 0 if it is not a duration.
     */
    private static long seconds(String duration) {
        if (!duration.matches("\\d{1,3}(:\\d{2}){1,2}")) return 0;
        String[] parts = duration.split(":");
        long seconds = Integer.parseInt(parts[0]);
        for (int i = 1; i < parts.length; i++) {
            int value = Integer.parseInt(parts[i]);
            if (value >= 60) return 0;
            seconds = seconds * 60 + value;
        }
        return seconds;
    }

    private static boolean isHttps(String url) {
        try {
            URI uri = URI.create(url);
            return "https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null;
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }
}
