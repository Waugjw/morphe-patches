package app.morphe.extension.music.patches;

import android.content.Context;
import android.content.SharedPreferences;
import app.morphe.extension.shared.Utils;

/** Device-local choices, shared by source video ID rather than playlist occurrence. */
final class PlaylistMappings {
    private final GlobalSongMappings cache = new GlobalSongMappings();
    private SharedPreferences prefs;

    private void load() {
        if (prefs != null) return;
        Context context = Utils.getContext();
        if (context == null) return;
        // Do not promote legacy per-occurrence choices to global choices without user consent.
        SharedPreferences source = context.getSharedPreferences("morphe_manual_song_global_mappings", Context.MODE_PRIVATE);
        cache.load(source.getAll());
        prefs = source;
    }

    synchronized boolean isEmpty() { load(); return cache.isEmpty(); }
    synchronized String get(String source) { load(); return cache.get(source); }
    String get(PlaylistTagsProto.Entry row) { return get(row.video()); }
    boolean containsKey(PlaylistTagsProto.Entry row) { return get(row) != null; }

    synchronized boolean put(PlaylistTagsProto.Entry row, String target) {
        load();
        if (prefs == null || !GlobalSongMappings.validPair(row.video(), target)) return false;
        prefs.edit().putString(row.video(), target).apply();
        cache.put(row.video(), target);
        Utils.runOnMainThread(() -> PlaylistShelfBinding.refresh(row, null));
        return true;
    }

    synchronized void remove(PlaylistTagsProto.Entry row) {
        load();
        if (prefs != null) prefs.edit().remove(row.video()).apply();
        cache.remove(row.video());
        PlaylistReplacement.queueChanged();
        Utils.runOnMainThread(() -> PlaylistShelfBinding.refresh(row, null));
    }

    synchronized void clear() {
        load();
        PlaylistReplacement.editRevision.incrementAndGet();
        if (prefs != null) prefs.edit().clear().apply();
        cache.clear();
        PlaylistReplacement.queueChanged();
        Utils.runOnMainThread(() -> PlaylistShelfBinding.refresh(null, null));
    }
}
