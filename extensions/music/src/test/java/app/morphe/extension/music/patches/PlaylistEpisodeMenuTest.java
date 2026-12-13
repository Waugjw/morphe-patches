package app.morphe.extension.music.patches;

import android.view.View;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import app.morphe.extension.music.patches.lyrics.LyricsTestEnv;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.StringRef;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.innertube.Menu.MenuItem;
import static app.morphe.extension.music.patches.UnavailableReplacementTest.*;
import static org.junit.Assert.*;

public class PlaylistEpisodeMenuTest {
    private boolean enabled;
    private final Map<String, StringRef> labels = new HashMap<>();

    @Before public void setup() throws Exception {
        LyricsTestEnv.bootstrap();
        enabled = Settings.MANUAL_MUSIC_REPLACEMENT.get();
        Settings.MANUAL_MUSIC_REPLACEMENT.save(true);
        ReplacementMappings.clear();
        var strings = (Map<String, StringRef>) field(StringRef.class, "strings").get(null);
        for (String key : List.of("morphe_music_replace_song", "morphe_music_replace_song_edit")) {
            labels.put(key, strings.put(key, StringRef.constant(key)));
        }
    }

    @After public void cleanup() throws Exception {
        ReplacementMappings.clear();
        Settings.MANUAL_MUSIC_REPLACEMENT.save(enabled);
        var strings = (Map<String, StringRef>) field(StringRef.class, "strings").get(null);
        labels.forEach((key, value) -> { if (value == null) strings.remove(key); else strings.put(key, value); });
    }

    static byte[] addToQueue(String id, int renderer) {
        return f(1, f(renderer, f(3, f(163162354,
                app.morphe.extension.music.shared.QueueAddEndpoints.videoAtEnd(id)))));
    }

    static byte[] episode(String id, byte[] menu) {
        // Episode navigation is a browse command; identity belongs to this row's content ID.
        return join(f(3, text("Original episode")), f(5, join(f(48687626, t(2, "MPEDepisode")),
                f(94476261, t(1, "native episode action")), f(144224893, new byte[0]))),
                f(18, t(1, id)), f(9, f(66439850, menu)));
    }

    @Test public void episodeBodyGetsOneActionAfterQueueWithoutChangingHeaderOrSections() throws Exception {
        byte[] before = join(f(8, t(1, "native header card")), f(1, f(77262503, t(1, "mark played"))));
        byte[] anchor = addToQueue(A, 77258115);
        byte[] after = join(f(1, f(66441108, t(1, "download"))), f(15, t(1, "native section")));
        byte[] menu = join(before, anchor, after);
        byte[] original = episode(A, menu);
        var entry = PlaylistShelfBinding.entry(original, "VLPLreadonly");
        assertNotNull(entry);
        assertEquals(A, entry.video());
        assertEquals("PLreadonly", entry.playlist());
        assertEquals("", entry.occurrence());
        byte[] shown = PlaylistMenuContext.shelfMenu(original, menu, "VLPLreadonly");
        assertNotNull(shown);
        var items = new ProtoMessage(shown).repeatedMessageField(1);
        assertEquals(4, items.size());
        byte[] injected = f(1, items.get(2).serializedBytes());
        assertArrayEquals(join(before, anchor, injected, after), shown);
        var renderer = MenuItem.parseFrom(items.get(2).serializedBytes()).getMenuNavigationItemRenderer();
        assertEquals(A, renderer.getMorpheReplaceSongVideoId());
        assertEquals("Original episode", renderer.getMorpheReplaceSongTitle());
        assertEquals("morphe_music_replace_song", renderer.getText().getRuns(0).getText());
        assertNull(PlaylistMenuContext.shelfMenu(original, shown, "VLPLreadonly"));
        assertArrayEquals(original, episode(A, menu));
    }

    @Test public void allSupportedNativeActionRenderersIdentifyHeaderlessMenus() {
        for (int renderer : new int[]{66441108, 66441155, 77258115, 77262503}) {
            byte[] menu = addToQueue(A, renderer);
            assertNotNull(PlaylistMenuContext.shelfMenu(episode(A, menu), menu, "VLPLreadonly"));
        }
    }

    @Test public void unrelatedAndUnscopedMenusStayUntouched() {
        byte[] menu = addToQueue(A, 77258115), original = episode(A, menu);
        for (String page : new String[]{"", "MPEDepisode", "VL", "VLRDradio", "VLOLAK5uyAlbum"}) {
            assertNull(PlaylistMenuContext.shelfMenu(original, menu, page));
        }
        assertNull(PlaylistMenuContext.shelfMenu(original, addToQueue(B, 77258115), "VLPLreadonly"));
        assertNull(PlaylistMenuContext.shelfMenu(original, f(8, t(1, "header only")), "VLPLreadonly"));
        assertNull(PlaylistMenuContext.shelfMenu(episode("invalid", menu), menu, "VLPLreadonly"));
        byte[] playlistContent = join(f(5, f(48687626, t(2, "VLPLreadonly"))), f(18, t(2, A)));
        assertNull(PlaylistMenuContext.shelfMenu(playlistContent, menu, "VLPLreadonly"));
    }

    @Test public void sourceIdentityAndEditActionSurviveReplacementAndRestore() throws Exception {
        byte[] menu = addToQueue(A, 77258115), original = episode(A, menu);
        assertTrue(ReplacementMappings.put(A, B, renderer(B)));
        byte[] shown = PlaylistMenuContext.shelfMenu(original, menu, "VLPLreadonly");
        var items = new ProtoMessage(shown).repeatedMessageField(1);
        var edit = MenuItem.parseFrom(items.get(items.size() - 1).serializedBytes()).getMenuNavigationItemRenderer();
        assertEquals(A, edit.getMorpheReplaceSongVideoId());
        assertEquals("morphe_music_replace_song_edit", edit.getText().getRuns(0).getText());
        assertEquals(A, PlaylistShelfBinding.entry(original, "VLPLreadonly").video());
        assertEquals("Title " + B, new ProtoMessage(bytes(prepare(row(original), "PLreadonly"))).messagePath(3, 1).stringField(1));
        ReplacementMappings.remove(A);
        assertArrayEquals(original, bytes(prepare(row(original), "PLreadonly")));
        assertNotNull(PlaylistMenuContext.shelfMenu(original, menu, "VLPLreadonly"));
    }

    @Test public void regularWatchIdentityAndKnownOccurrencesRemainStrict() {
        byte[] menu = addToQueue(A, 66441108);
        byte[] original = join(f(3, text("Music")), f(5, watch(A, "PLreadonly", "one")), f(18, t(1, A)));
        assertEquals("one", PlaylistShelfBinding.entry(original, "VLPLreadonly").occurrence());
        assertNotNull(PlaylistMenuContext.shelfMenu(original, menu, "VLPLreadonly"));
        byte[] conflict = join(f(5, watch(A, "PLreadonly", "one")), f(18, t(1, B)));
        assertNull(PlaylistShelfBinding.entry(conflict, "VLPLreadonly"));
        assertNull(PlaylistMenuContext.shelfMenu(original, addToQueue(B, 66441108), "VLPLreadonly"));
        assertNull(PlaylistMenuContext.shelfMenu(original, join(menu, f(1, f(66441108, f(3,
                watch(A, "PLreadonly", "two"))))), "VLPLreadonly"));
    }

    static byte[] likeHeader(String id) {
        return f(17, join(t(1, "like_toggle_button."), t(2, id)));
    }

    @Test public void reportedMissingEntryUsesThisRowsHeaderAndKeepsSourceAcrossEdit() throws Exception {
        String id = "8EIeK68l0VU";
        byte[] menu = join(likeHeader(id), addToQueue(id, 77258115));
        byte[] original = join(f(3, text("Episode")), f(5, f(48687626, t(2, "MPEDepisode"))),
                f(9, f(66439850, menu)));
        var page = new NativePage(); page.browseId = "VLPLcollaborative";
        Object nativeRow = row(original);
        PlaylistMenuContext.attachPage(page);
        try {
            assertEquals(id, PlaylistShelfBinding.entry(original, page.browseId).video());
            assertNotNull(PlaylistMenuContext.nativeShelfMenu(row(menu), page.root, nativeRow));
            assertEquals(id, PlaylistShelfBinding.boundEntry(nativeRow).video());
            assertTrue(ReplacementMappings.put(id, B, renderer(B)));
            assertTrue(ReplacementMappings.put(B, C, renderer(C)));
            byte[] edit = PlaylistMenuContext.nativeShelfMenu(row(join(likeHeader(B), addToQueue(B, 77258115))),
                    page.root, nativeRow);
            assertNotNull(edit);
            var items = new ProtoMessage(edit).repeatedMessageField(1);
            assertEquals(id, items.get(items.size() - 1).messageField(66441155).stringField(536870903));
            assertEquals(id, PlaylistShelfBinding.boundEntry(nativeRow).video());
        } finally { PlaylistMenuContext.detachPage(page); }
    }

    @Test public void enrichedMenuCanIdentifyOnlyItsNativePlaylistRowAndRetainsThatBinding() {
        byte[] storedMenu = addToQueue(A, 77258115);
        byte[] original = join(f(3, text("Episode")), f(5, f(48687626, t(2, "MPEDepisode"))),
                f(9, f(66439850, storedMenu)));
        var page = new NativePage(); page.browseId = "VLPLcollaborative";
        Object nativeRow = row(original);
        assertNull(PlaylistShelfBinding.entry(original, page.browseId));
        PlaylistMenuContext.attachPage(page);
        try {
            assertNotNull(PlaylistMenuContext.nativeShelfMenu(row(join(storedMenu, likeHeader(A))), page.root, nativeRow));
            assertEquals(A, PlaylistShelfBinding.boundEntry(nativeRow).video());
            page.browseId = "VLPLother";
            assertNull(PlaylistMenuContext.nativeShelfMenu(row(join(storedMenu, likeHeader(A))), page.root, nativeRow));
        } finally { PlaylistMenuContext.detachPage(page); }
        assertNull(PlaylistMenuContext.nativeShelfMenu(row(join(storedMenu, likeHeader(A))),
                new View(Utils.getContext()), row(original)));
        assertNull(PlaylistMenuContext.shelfMenu(original, join(addToQueue(B, 77258115), likeHeader(B)), "VLPLcollaborative"));
    }

    @Test public void headerFallbackRejectsContradictoryIdentityAndAlreadyTransformedRows() {
        byte[] menu = join(likeHeader(A), addToQueue(A, 66441108));
        byte[] own = join(f(3, text("Song")), f(9, f(66439850, menu)));
        assertNull(PlaylistMenuContext.shelfMenu(join(own, f(5, watch(B, "PLtest", "two"))), menu, "VLPLtest"));
        assertNull(PlaylistMenuContext.shelfMenu(join(own, f(5, watch(A, "PLother", "one"))), menu, "VLPLtest"));
        assertNull(PlaylistMenuContext.shelfMenu(join(own, f(18, t(2, "PLnested"))), menu, "VLPLtest"));
        assertNull(PlaylistMenuContext.shelfMenu(own, menu, "FEmusic_home"));
        assertNull(PlaylistMenuContext.shelfMenu(new byte[0], menu, "VLPLtest"));
        byte[] shown = PlaylistMenuContext.shelfMenu(own, menu, "VLPLtest");
        assertNotNull(shown);
        byte[] copied = PlaylistDisplay.path(own, ignored -> shown, 9, 66439850);
        assertNull(PlaylistShelfBinding.entry(copied, "VLPLtest"));
    }

    private static final class NativePage implements PlaylistMenuContext.Page {
        final View root = new View(Utils.getContext());
        String browseId;
        public View patch_playlistPageRoot() { return root; }
        public String patch_playlistBrowseId() { return browseId; }
    }

    @Test public void nativeOpenChecksPageBrowseIdEntryAndMenuBeforeInsertion() {
        var page = new NativePage();
        byte[] menu = addToQueue(A, 77258115), original = episode(A, menu);
        Object nativeMenu = row(menu), nativeRow = row(original);
        assertNull(PlaylistMenuContext.nativeShelfMenu(nativeMenu, page.root, nativeRow));
        PlaylistMenuContext.attachPage(page);
        try {
            assertNull(PlaylistMenuContext.nativeShelfMenu(nativeMenu, page.root, nativeRow));
            page.browseId = "MPEDepisode";
            assertNull(PlaylistMenuContext.nativeShelfMenu(nativeMenu, page.root, nativeRow));
            page.browseId = "VLPLcollaborative";
            assertNull(PlaylistMenuContext.nativeShelfMenu(nativeMenu, page.root, row(new byte[0])));
            assertNull(PlaylistMenuContext.nativeShelfMenu(row(addToQueue(B, 77258115)), page.root, nativeRow));
            byte[] shown = PlaylistMenuContext.nativeShelfMenu(nativeMenu, page.root, nativeRow);
            assertNotNull(shown);
            assertEquals(2, new ProtoMessage(shown).repeatedMessageField(1).size());
            Settings.MANUAL_MUSIC_REPLACEMENT.save(false);
            assertNull(PlaylistMenuContext.nativeShelfMenu(nativeMenu, page.root, nativeRow));
        } finally {
            PlaylistMenuContext.detachPage(page);
        }
        assertNull(PlaylistMenuContext.nativeShelfMenu(nativeMenu, page.root, nativeRow));
    }

    @Test public void collaborativeRowNeedsNoRemovePermissionOrOccurrenceToOpenMenu() throws Exception {
        var page = new NativePage();
        page.browseId = "VLPLcollaborative";
        byte[] menu = addToQueue(A, 66441108);
        byte[] original = join(f(3, text("Collaborative song")), f(5, watch(A, "", "")),
                f(9, f(66439850, menu)));
        PlaylistMenuContext.attachPage(page);
        try {
            var entry = PlaylistShelfBinding.entry(original, page.browseId);
            assertEquals("PLcollaborative", entry.playlist());
            assertEquals("", entry.occurrence());
            byte[] shown = PlaylistMenuContext.nativeShelfMenu(row(menu), page.root, row(original));
            assertNotNull(shown);
            var items = new ProtoMessage(shown).repeatedMessageField(1);
            assertEquals(A, MenuItem.parseFrom(items.get(1).serializedBytes())
                    .getMenuNavigationItemRenderer().getMorpheReplaceSongVideoId());
            assertTrue(ReplacementMappings.put(entry.video(), B, renderer(B)));
            assertEquals(B, ReplacementMappings.target(A));
        } finally {
            PlaylistMenuContext.detachPage(page);
        }
    }

    @Test public void nativePlaylistRowKeepsItsScopeWhenSenderIsOutsideFragmentRoot() {
        byte[] menu = addToQueue(A, 77258115), original = episode(A, menu);
        View sender = new View(Utils.getContext());
        Object unbound = row(original);
        assertNull(PlaylistMenuContext.nativeShelfMenu(row(menu), sender, unbound));
        Object bound = prepare(unbound, "PLcollaborative");
        assertNotNull(PlaylistMenuContext.nativeShelfMenu(row(menu), sender, bound));
        assertNull(PlaylistMenuContext.nativeShelfMenu(row(addToQueue(B, 77258115)), sender, bound));
        // Equal payloads are insufficient: the exact item must have native shelf provenance.
        assertNull(PlaylistMenuContext.nativeShelfMenu(row(menu), sender, row(original)));
        var page = new NativePage();
        page.browseId = "VLPLother";
        PlaylistMenuContext.attachPage(page);
        try {
            // A content ID cannot override the native shelf's known playlist.
            assertNull(PlaylistMenuContext.nativeShelfMenu(row(menu), page.root, bound));
        } finally {
            PlaylistMenuContext.detachPage(page);
        }
    }

    @Test public void nativeOpenRejectsContradictoryHeaderAndDifferentPlaylist() {
        var page = new NativePage();
        page.browseId = "VLPLcollaborative";
        byte[] menu = addToQueue(A, 66441108);
        byte[] original = join(f(3, text("Collaborative song")), f(5, watch(A, "PLcollaborative", "one")));
        PlaylistMenuContext.attachPage(page);
        try {
            byte[] otherHeader = join(menu, f(17, join(t(1, "like_toggle_button."), t(2, B))));
            assertNull(PlaylistMenuContext.nativeShelfMenu(row(otherHeader), page.root, row(original)));
            page.browseId = "VLPLdifferent";
            assertNull(PlaylistMenuContext.nativeShelfMenu(row(menu), page.root, row(original)));
        } finally {
            PlaylistMenuContext.detachPage(page);
        }
    }

}
