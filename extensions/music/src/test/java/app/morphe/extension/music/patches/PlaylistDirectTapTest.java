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

public class PlaylistDirectTapTest {
    private static final String A = "AAAAAAAAAAA", B = "BBBBBBBBBBB";
    private static final int MUSIC_CONFIG = 136_656_028;

    private static class Tap implements PlaylistTrackTapPatch.Command {
        int copies;

        public Object patch_copyPlaylistTrackCommand(byte[] endpoint) {
            copies++;
            return new ProtoMessage(endpoint);
        }

        public Object patch_createSingleTrackCommand(Object watch) { throw new AssertionError(); }
        public Object patch_createReplacementTrackCommand(byte[] watch) { throw new AssertionError(); }
        public Object patch_createQueueAddCommand(byte[] command) { throw new AssertionError(); }
        public Object patch_getWatchEndpoint() { throw new AssertionError(); }
        public byte[] patch_serializeWatchEndpoint(Object watch) { throw new AssertionError(); }
    }

    private static byte[] watch(String video, String playlist, String occurrence, int index) {
        byte[] bytes = append(new byte[]{24, (byte) index}, 1, utf8(video));
        return append(append(bytes, 2, utf8(playlist)), 13, utf8(occurrence));
    }

    private static ReplacementMappings.Selection selection(String target) {
        byte[] other = append(watch(B, "RDwrong", "other", 7), 5, utf8("radio"));
        byte[] config = append(new byte[]{16, 1}, 5, watch(B, "RDwrong", "redirect", 0));
        other = append(other, MUSIC_CONFIG, append(new byte[0], 136_657_325, config));
        byte[] renderer = append(append(new byte[0], 10, utf8(B)), 7, append(new byte[0], 48_687_757, other));
        return new ReplacementMappings.Selection(target, new ReplacementMappings.Track("B", "", "", 60), renderer);
    }

    @Test
    public void directPlaylistTapStartsWithBAndKeepsSelectedOccurrenceAndIndex() {
        for (int index : new int[]{0, 2}) {
            Tap command = new Tap();
            byte[] original = watch(A, "PLoriginal", "occ-" + index, index);
            original = append(original, 91, utf8("opaque playlist context"));
            byte[] source = append(append(original, 9, utf8("source-only")), MUSIC_CONFIG, new byte[]{16, 2});
            ProtoMessage first = (ProtoMessage) PlaylistTrackTapPatch.playlistTap(command, source, selection(B));
            assertEquals(1, command.copies);
            assertEquals(B, first.stringField(1));
            assertEquals("PLoriginal", first.stringField(2));
            assertEquals(index, first.varintField(3));
            assertEquals("occ-" + index, first.stringField(13));
            assertEquals("", first.stringField(5));
            assertEquals("", first.stringField(9));
            assertEquals(1, first.messagePath(MUSIC_CONFIG, 136_657_325).varintField(2));
            assertTrue(first.messagePath(MUSIC_CONFIG, 136_657_325, 5).isEmpty());
            assertArrayEquals(PlaylistDisplay.without(original, 1), PlaylistDisplay.without(first.serializedBytes(), 1, MUSIC_CONFIG));
            assertEquals(A, new ProtoMessage(source).stringField(1));
        }
    }

    @Test
    public void queueJumpsRadioAndStaleMappingsDoNotStartPlaylistReplacements() {
        Tap command = new Tap();
        byte[] source = watch(A, "PLoriginal", "occ", 1);
        assertSame(command, PlaylistTrackTapPatch.playlistTap(command, append(source, 5, utf8("jump")), selection(B)));
        assertSame(command, PlaylistTrackTapPatch.playlistTap(command, watch(A, "RDmix", "occ", 1), selection(B)));
        assertSame(command, PlaylistTrackTapPatch.playlistTap(command, source, null));
        assertSame(command, PlaylistTrackTapPatch.playlistTap(command, source, selection("CCCCCCCCCCC")));
        assertEquals(0, command.copies);
    }
}
