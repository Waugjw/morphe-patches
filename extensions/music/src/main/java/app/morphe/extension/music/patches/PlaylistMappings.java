package app.morphe.extension.music.patches;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.HashMap;
import java.util.Map;
import app.morphe.extension.shared.Utils;

/** Device-local user choices, kept separate from the feature switch. */
final class PlaylistMappings {
    private final Map<PlaylistTagsProto.Entry, String> cache = new HashMap<>();
    private SharedPreferences prefs;

    private void load() {
        if (prefs != null) return;
        Context context = Utils.getContext();
        if (context == null) return;
        SharedPreferences source = context.getSharedPreferences("morphe_manual_song_mappings", Context.MODE_PRIVATE);
        for (var item : source.getAll().entrySet()) {
            String[] parts = item.getKey().split("\\.", -1);
            if (parts.length != 3 || !(item.getValue() instanceof String target)
                    || !target.matches("[A-Za-z0-9_-]{11}") || !parts[2].matches("[A-Za-z0-9_-]{11}")) continue;
            try {
                var entry = new PlaylistTagsProto.Entry(unescape(parts[0]), unescape(parts[1]), parts[2]);
                if (!entry.playlist().isEmpty() && !entry.occurrence().isEmpty() && key(entry).equals(item.getKey()))
                    cache.put(entry, target);
            } catch (IllegalArgumentException ignored) { /* Ignore malformed entries independently. */ }
        }
        prefs = source;
    }

    private static String escape(String value) {
        return java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(
                value.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    private static String unescape(String value) {
        return new String(java.util.Base64.getUrlDecoder().decode(value), java.nio.charset.StandardCharsets.UTF_8);
    }

    private static String key(PlaylistTagsProto.Entry row) {
        return escape(row.playlist()) + "." + escape(row.occurrence()) + "." + row.video();
    }

    synchronized boolean isEmpty() { load(); return cache.isEmpty(); }
    synchronized String get(PlaylistTagsProto.Entry row) { load(); return cache.get(row); }
    synchronized boolean containsKey(PlaylistTagsProto.Entry row) { return get(row) != null; }
    synchronized void put(PlaylistTagsProto.Entry row, String target) {
        load();
        if (prefs == null) return;
        prefs.edit().putString(key(row), target).apply();
        cache.put(row, target);
        Utils.runOnMainThread(() -> PlaylistShelfBinding.refresh(row, null));
    }
    synchronized void remove(PlaylistTagsProto.Entry row) {
        load();
        if (prefs != null) prefs.edit().remove(key(row)).apply();
        cache.remove(row);
        PlaylistReplacement.queueChanged();
        Utils.runOnMainThread(() -> PlaylistShelfBinding.refresh(row, null));
    }
    synchronized void clear() {
        load();
        if (prefs != null) prefs.edit().clear().apply();
        cache.clear();
        PlaylistReplacement.editRevision.incrementAndGet();
        Utils.runOnMainThread(() -> PlaylistShelfBinding.refresh(null, null));
    }
}
