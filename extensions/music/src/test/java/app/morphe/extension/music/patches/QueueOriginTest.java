/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import static app.morphe.extension.music.patches.PlaylistDisplay.append;
import static app.morphe.extension.music.patches.PlaylistDisplay.utf8;
import static org.junit.Assert.*;

import org.junit.Test;

public class QueueOriginTest {
    private static final String B = "BBBBBBBBBBB";
    private static final String X = "XXXXXXXXXXX";

    private static byte[] renderer(String video, String occurrence) {
        return renderer(video, occurrence, 1);
    }

    private static byte[] renderer(String video, String occurrence, int type) {
        byte[] watch = append(new byte[0], 1, utf8(video));
        watch = append(watch, 136_656_028, append(new byte[0], 136_657_325, new byte[]{16, (byte) type}));
        watch = append(watch, 2, utf8("PLoriginal"));
        watch = append(watch, 13, utf8(occurrence));
        return append(append(new byte[0], 10, utf8(video)), 7, append(new byte[0], 48_687_757, watch));
    }

    private static final ReplacementMappings.Selection selection = new ReplacementMappings.Selection(
            X, new ReplacementMappings.Track("X", "artist", "", 60), renderer(X, "target"));

    @Test
    public void duplicateOccurrencesKeepIndependentOrigins() {
        for (String occurrence : new String[]{"first", "second"}) {
            byte[] original = renderer(B, occurrence);
            byte[] replaced = QueueOrigin.replaceRenderer(original, selection);
            assertEquals(X, QueueOrigin.renderer(replaced).stringField(10));
            assertEquals("target", QueueOrigin.entry(replaced).occurrence());
            var saved = QueueOrigin.source(replaced);
            assertEquals(occurrence, saved.entry().occurrence());
            assertEquals("PLoriginal", saved.entry().playlist());
            assertArrayEquals(original, saved.original());
            assertFalse(saved.video());
        }
    }

    @Test
    public void wrappedRowKeepsEnvelopeWithoutOldCounterpart() {
        byte[] original = append(new byte[0], 1, append(new byte[0], 51_779_701, renderer(B, "first")));
        original = append(append(original, 2, utf8("old counterpart")), 42, utf8("envelope"));
        byte[] replaced = QueueOrigin.replaceRenderer(original, selection);
        assertArrayEquals(selection.renderer(), QueueOrigin.renderer(replaced).serializedBytes());
        assertTrue(new ProtoMessage(replaced).messageField(2).isEmpty());
        assertEquals("envelope", new ProtoMessage(replaced).stringField(42));
        assertArrayEquals(original, QueueOrigin.source(replaced).original());
    }

    @Test
    public void rejectsMismatchedSourceAndTarget() {
        byte[] original = renderer(B, "first");
        assertNull(QueueOrigin.source(QueueOrigin.mark(original, original, X, false)));
        byte[] stale = append(PlaylistDisplay.without(original, 10), 10, utf8("CCCCCCCCCCC"));
        assertNull(QueueOrigin.source(QueueOrigin.mark(selection.renderer(), stale, X, false)));
        assertTrue(QueueOrigin.source(QueueOrigin.mark(original, original, X, true)).video());
    }

    @Test
    public void moveRequiresOneNewRowAndUnchangedNeighbors() {
        Object a = new Object(), b = new Object(), duplicate = new Object(), x = new Object();
        Object[] before = {a, b, duplicate};
        assertTrue(ManualSongReplacement.inserted(before, new Object[]{a, x, b, duplicate}, 1));
        assertTrue(ManualSongReplacement.inserted(before, new Object[]{a, b, x, duplicate}, 2));
        assertFalse(ManualSongReplacement.inserted(before, new Object[]{a, b, b, duplicate}, 1));
        assertFalse(ManualSongReplacement.inserted(before, new Object[]{a, x, duplicate, b}, 1));
    }

    @Test
    public void videoAndAudioRestoreTheSamePairAfterSerialization() {
        for (int videoType : new int[]{2, 3}) {
            byte[] original = renderer(B, "video", videoType);
            byte[] audio = QueueOrigin.replaceRenderer(original, selection);
            byte[] video = QueueOrigin.mark(original, original, X, true);
            for (byte[] payload : new byte[][]{audio, video}) {
                var restored = QueueOrigin.source(payload.clone());
                assertNotNull(restored);
                assertEquals(payload == video, restored.video());
                var pair = ManualSongReplacement.pairForPayload(restored.original(), restored.entry(), selection);
                assertEquals(new ManualSongReplacement.Pair(B, X), pair);
                assertTrue(pair.includes(QueueOrigin.videoId(payload)));
                assertFalse(pair.includes("CCCCCCCCCCC"));
                assertFalse(ManualSongReplacement.unavailableVideo(X, selection, pair));
            }
        }
    }

    @Test
    public void invalidVideoDoesNotOfferAnUnrelatedVersion() {
        for (int type : new int[]{0, 1}) {
            byte[] original = renderer(B, "audio", type);
            var pair = ManualSongReplacement.pairForPayload(original, QueueOrigin.entry(original), selection);
            assertNull(pair);
            assertTrue(ManualSongReplacement.unavailableVideo(X, selection, pair));
            assertFalse(ManualSongReplacement.unavailableVideo(B, selection, pair));
        }
    }

    @Test
    public void staleModeAndTargetAreRejected() {
        byte[] original = renderer(B, "one", 2);
        assertNull(QueueOrigin.source(QueueOrigin.mark(selection.renderer(), original, X, true)));
        var stale = new ReplacementMappings.Selection("CCCCCCCCCCC", selection.track(), selection.renderer());
        assertNull(ManualSongReplacement.pairForPayload(original, QueueOrigin.entry(original), stale));
    }

    @Test
    public void metadataRefreshDoesNotNestOriginsOrChangeThePlayingId() {
        byte[] original = renderer(B, "source", 2);
        byte[] once = QueueOrigin.replaceRenderer(original, selection);
        byte[] twice = QueueOrigin.mark(once, original, X, false);
        assertArrayEquals(once, twice);
        assertEquals(X, QueueOrigin.videoId(twice));
        assertEquals(X, QueueOrigin.entry(twice).video());
        assertArrayEquals(original, QueueOrigin.source(twice).original());
    }
}
