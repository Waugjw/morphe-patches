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
}
