package app.morphe.extension.music.patches;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.Base64;
import java.util.Map;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import app.morphe.extension.music.patches.lyrics.LyricsTestEnv;
import app.morphe.extension.shared.Utils;
import static app.morphe.extension.music.patches.UnavailableReplacementTest.*;
import static org.junit.Assert.*;

public class ReplacementMigrationTest {
    private SharedPreferences oldStore, newStore;

    private void restart() throws Exception {
        field(ReplacementMappings.class, "preferences").set(null, null);
        ((Map<?, ?>) field(ReplacementMappings.class, "selections").get(null)).clear();
    }

    @Before public void setup() throws Exception {
        LyricsTestEnv.bootstrap();
        oldStore = Utils.getContext().getSharedPreferences("morphe_manual_song_global_mappings", Context.MODE_PRIVATE);
        newStore = Utils.getContext().getSharedPreferences("morphe_music_song_replacements", Context.MODE_PRIVATE);
        oldStore.edit().clear().apply();
        newStore.edit().clear().apply();
        restart();
    }

    @After public void cleanup() throws Exception {
        oldStore.edit().clear().apply();
        newStore.edit().clear().apply();
        restart();
    }

    private String encoded(String target) {
        return Base64.getEncoder().encodeToString(renderer(target));
    }

    private void legacy(String source, String target) {
        oldStore.edit().putString(source, target).putString("native." + source, encoded(target))
                .putString("meta." + source, "legacy metadata retained unchanged").apply();
    }

    @Test public void migratesIndependentMappingsAndPreservesLegacyAndBackup() throws Exception {
        legacy(A, B);
        legacy(B, C);
        var original = oldStore.getAll();
        assertEquals(B, ReplacementMappings.target(A));
        assertEquals(C, ReplacementMappings.target(B));
        assertEquals("Title " + B, ReplacementMappings.selection(A).track().title());
        assertArrayEquals(renderer(B), ReplacementMappings.selection(A).renderer());
        assertEquals(encoded(B), newStore.getString(A, null));
        assertEquals(original, oldStore.getAll());
        var backup = ReplacementMappings.backup();
        newStore.edit().clear().apply();
        oldStore.edit().clear().apply();
        restart();
        ReplacementMappings.restore(backup);
        assertEquals(B, ReplacementMappings.target(A));
        assertEquals(C, ReplacementMappings.target(B));
        assertArrayEquals(renderer(B), ReplacementMappings.selection(A).renderer());
    }

    @Test public void newerChoiceWinsAndMigrationDoesNotRepeatAfterRestart() throws Exception {
        legacy(A, B);
        legacy(B, C);
        newStore.edit().putString(A, encoded(C)).apply();
        assertEquals(C, ReplacementMappings.target(A));
        assertEquals(C, ReplacementMappings.target(B));
        long version = ReplacementMappings.version;
        restart();
        assertEquals(C, ReplacementMappings.target(A));
        assertEquals(version, ReplacementMappings.version);
        ReplacementMappings.remove(A);
        restart();
        assertNull(ReplacementMappings.target(A));
        assertEquals(C, ReplacementMappings.target(B));
        ReplacementMappings.clear();
        restart();
        assertTrue(ReplacementMappings.isEmpty());
        assertEquals(B, oldStore.getString(A, null));
    }

    @Test public void rejectsIncompleteCorruptAndMismatchedRecordsWithoutDeletingThem() throws Exception {
        legacy(A, B);
        oldStore.edit().putString("native." + A, encoded(C))
                .putString(B, C).putString("native." + B, "not base64!")
                .putString(C, A).putString("bad-id", B).apply();
        var original = oldStore.getAll();
        assertTrue(ReplacementMappings.isEmpty());
        assertEquals(original, oldStore.getAll());
        assertFalse(newStore.contains(A));
        assertFalse(newStore.contains(B));
        assertFalse(newStore.contains(C));
    }

    @Test public void rejectsSelfMappingInvalidTargetAndOversizedRenderer() {
        oldStore.edit().putString(A, A).putString("native." + A, encoded(A))
                .putString(B, "invalid").putString("native." + B, encoded(C))
                .putString(C, B).putString("native." + C, "A".repeat(180000)).apply();
        assertTrue(ReplacementMappings.isEmpty());
        assertFalse(newStore.contains(A));
        assertFalse(newStore.contains(B));
        assertFalse(newStore.contains(C));
    }
}
