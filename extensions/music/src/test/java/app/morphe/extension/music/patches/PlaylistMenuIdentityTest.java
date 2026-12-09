package app.morphe.extension.music.patches;

import com.google.protobuf.CodedOutputStream;
import java.io.ByteArrayOutputStream;
import org.junit.Test;
import static org.junit.Assert.*;

/** Native field paths checked against YouTube Music 9.49.51, not localized labels. */
public final class PlaylistMenuIdentityTest {
    private static final String SOURCE = "UTOZWO1rGzE", OTHER = "bXJl5HbHfI0";

    private static byte[] message(int field, byte[] value) throws Exception {
        var bytes = new ByteArrayOutputStream();
        var out = CodedOutputStream.newInstance(bytes);
        out.writeByteArray(field, value);
        out.flush();
        return bytes.toByteArray();
    }

    private static byte[] watch(String id, long type) throws Exception {
        var config = new ByteArrayOutputStream();
        var fields = CodedOutputStream.newInstance(config);
        fields.writeUInt64(2, type);
        fields.flush();
        var watch = new ByteArrayOutputStream();
        fields = CodedOutputStream.newInstance(watch);
        fields.writeString(1, id);
        fields.writeByteArray(136_656_028, message(136_657_325, config.toByteArray()));
        fields.flush();
        return message(48_687_757, watch.toByteArray());
    }

    private static byte[] menu(String source, String fallback, long type, String label) throws Exception {
        var target = new ByteArrayOutputStream();
        var fields = CodedOutputStream.newInstance(target);
        fields.writeString(1, source);
        fields.writeString(2, "PL1");
        fields.writeByteArray(4, watch(fallback, type));
        fields.flush();
        var item = new ByteArrayOutputStream();
        item.write(message(1, message(1, label.getBytes(java.nio.charset.StandardCharsets.UTF_8))));
        item.write(message(3, message(163_162_354, message(1, target.toByteArray()))));
        return message(1, message(66_441_108, item.toByteArray()));
    }

    @Test public void nativeQueueTargetIdentifiesTheMenuWithoutOccurrenceOrToken() throws Exception {
        byte[] menu = menu(SOURCE, SOURCE, 2, "Phát video tiếp theo");
        var entry = PlaylistDisplay.menuEntry(menu);
        assertEquals(new PlaylistTagsProto.Entry("PL1", "", SOURCE), entry);
        assertNull(PlaylistTagsProto.entry(menu));
        assertEquals(2, PlaylistDisplay.menuType(menu, entry));
        assertEquals(PlaylistVideoType.UNKNOWN, PlaylistVideoType.fromMenu(menu, OTHER));
    }

    @Test public void officialAudioAndUnknownTypesNeverBecomeVideosFromTheirLabel() throws Exception {
        for (long type : new long[]{0, 1, 4, 5, 6, 7, 8, 9}) {
            byte[] menu = menu(SOURCE, SOURCE, type, "Phát video tiếp theo");
            assertFalse(PlaylistVideoType.eligible(PlaylistVideoType.fromMenu(menu, SOURCE)));
        }
        for (long type : new long[]{2, 3}) {
            for (String label : new String[]{"Phát bài hát tiếp theo", "Play next", ""}) {
                assertTrue(PlaylistVideoType.eligible(
                        PlaylistVideoType.fromMenu(menu(SOURCE, SOURCE, type, label), SOURCE)));
            }
        }
    }

    @Test public void conflictingQueueTargetCannotUseAnotherVideosType() throws Exception {
        assertEquals(PlaylistVideoType.CONFLICT,
                PlaylistVideoType.fromMenu(menu(OTHER, SOURCE, 2, ""), SOURCE));
        assertEquals(PlaylistVideoType.UNKNOWN,
                PlaylistVideoType.fromMenu(menu(SOURCE, OTHER, 2, ""), SOURCE));
    }

    @Test public void rowTapRetainsTheSameNativeClassification() throws Exception {
        assertEquals(2, PlaylistVideoType.fromTap(new ProtoMessage(watch(SOURCE, 2)), SOURCE));
        assertEquals(3, PlaylistVideoType.fromTap(new ProtoMessage(
                message(169_495_254, watch(SOURCE, 3))), SOURCE));
        assertFalse(PlaylistVideoType.eligible(
                PlaylistVideoType.fromTap(new ProtoMessage(watch(SOURCE, 1)), SOURCE)));
    }

    @Test public void conflictingPlaylistItemsAreNotReducedToTheFirstCandidate() throws Exception {
        var menu = new ByteArrayOutputStream();
        menu.write(menu(SOURCE, SOURCE, 2, ""));
        menu.write(menu(OTHER, OTHER, 2, ""));
        assertNull(PlaylistTagsProto.menuEntry(menu.toByteArray()));
    }
    @Test public void missingMenuPlaylistUsesOnlyTheOpenedRowsContext() throws Exception {
        byte[] menu = menu(SOURCE, SOURCE, 2, "");
        menu = PlaylistDisplay.path(menu, target -> NativePlaylistReplacement.without(target, 2),
                1, 66_441_108, 3, 163_162_354, 1);
        assertNull(PlaylistTagsProto.menuEntry(menu));
        var tap = new ByteArrayOutputStream();
        tap.write(watch(SOURCE, 2));
        byte[] rowTap = PlaylistDisplay.path(tap.toByteArray(), body ->
                NativePlaylistReplacement.appendBytes(body, 2, "PL1".getBytes()), 48_687_757);
        var entry = PlaylistTagsProto.menuEntry(rowTap, menu);
        assertEquals(new PlaylistTagsProto.Entry("PL1", "", SOURCE), entry);
        byte[] marked = PlaylistDisplay.markMenu(menu, entry, 2);
        assertEquals(entry, PlaylistDisplay.menuEntry(marked));
        assertFalse(PlaylistTagsProto.menuAgreesWith(menu,
                new PlaylistTagsProto.Entry("PL1", "", OTHER)));
    }

    @Test public void destinationAudioRetainsOriginalVideoIdentityWithoutAnyTokenCache() throws Exception {
        var source = new PlaylistTagsProto.Entry("PL1", "occA", SOURCE);
        byte[] nativeAudioMenu = menu(OTHER, OTHER, 1, "Play song next");
        byte[] marked = PlaylistDisplay.markMenu(nativeAudioMenu, source, 2, OTHER);
        assertEquals(source, PlaylistDisplay.menuEntry(marked.clone()));
        assertEquals(2, PlaylistDisplay.menuType(marked.clone(), source));
        assertEquals(1, PlaylistVideoType.fromMenu(marked, OTHER));
        assertSame(marked, PlaylistDisplay.markMenu(marked, source, 2, OTHER));
        byte[] wrongMenu = PlaylistDisplay.path(marked, target ->
                NativePlaylistReplacement.appendBytes(NativePlaylistReplacement.without(target, 1), 1,
                        "yfgu1ZJEDR4".getBytes()), 1, 66_441_108, 3, 163_162_354, 1);
        assertNull(PlaylistDisplay.menuEntry(wrongMenu));
    }

    @Test public void everyNativeDestinationActionKeepsItsOpaqueParameters() throws Exception {
        var original = new PlaylistTagsProto.Entry("PL1", "occA", SOURCE);
        byte[] targetMenu = new byte[0];
        String[] actions = {"Play Next", "Share", "Download", "Like", "Add to Queue", "Save to playlist"};
        for (String action : actions) {
            byte[] opaque = (action + ":" + OTHER).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            targetMenu = NativePlaylistReplacement.appendBytes(targetMenu, 1,
                    message(66_441_108, message(3, message(1234, opaque))));
        }
        byte[] targetRenderer = message(19, message(66_439_850, targetMenu));
        byte[] rewritten = PlaylistDisplay.replacementMenu(menu(SOURCE, SOURCE, 2, ""),
                original, 2, OTHER, targetRenderer);
        var actual = new ProtoMessage(rewritten).repeatedMessageField(1);
        var expected = new ProtoMessage(targetMenu).repeatedMessageField(1);
        assertEquals(6, actual.size());
        for (int i = 0; i < 6; i++) assertArrayEquals(expected.get(i).serializedBytes(), actual.get(i).serializedBytes());
        assertEquals(original, PlaylistDisplay.menuEntry(rewritten));
        assertTrue(NativePlaylistReplacement.hasMenu(targetRenderer));
        assertFalse(NativePlaylistReplacement.hasMenu(new byte[0]));
        // An unavailable B menu must not expose any of A's media actions.
        byte[] missing = PlaylistDisplay.replacementMenu(menu(SOURCE, SOURCE, 2, ""),
                original, 2, OTHER, new byte[0]);
        assertTrue(new ProtoMessage(missing).repeatedMessageField(1).isEmpty());
    }

}
