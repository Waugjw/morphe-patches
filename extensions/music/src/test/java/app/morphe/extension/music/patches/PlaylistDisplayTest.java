package app.morphe.extension.music.patches;

import java.io.ByteArrayOutputStream;
import com.google.protobuf.CodedOutputStream;
import org.junit.Test;
import app.morphe.extension.music.patches.jam.QueueCommand;
import static org.junit.Assert.*;

public class PlaylistDisplayTest {
    static byte[] field(int tag, byte[] value) throws Exception {
        var bytes = new ByteArrayOutputStream();
        var out = CodedOutputStream.newInstance(bytes);
        out.writeByteArray(tag, value);
        out.flush();
        return bytes.toByteArray();
    }
    @Test public void previewNeedsForwardPlaybackWithoutASeekJump() {
        assertFalse(ReplacementPreview.progressed(-1, 1000, 1000));
        assertFalse(ReplacementPreview.progressed(1000, 1000, 1000));
        assertFalse(ReplacementPreview.progressed(1000, 20000, 1000));
        assertFalse(ReplacementPreview.progressed(3000, 1000, 1000));
        assertTrue(ReplacementPreview.progressed(1000, 2000, 1000));
    }

    @Test public void queueCommandsUseMappedIdWithColdMetadata() throws Exception {
        String from = "UTOZWO1rGzE", to = "BQqf7AuZpYM";
        for (boolean next : new boolean[]{true, false}) {
            byte[] before = field(1, field(66441108, field(3, QueueCommand.encode(from, next))));
            byte[] after = PlaylistDisplay.queueMenu(before, from, to);
            byte[] command = new ProtoMessage(after).messagePath(1, 66441108, 3).serializedBytes();
            assertArrayEquals(QueueCommand.decode(QueueCommand.encode(to, next)), QueueCommand.decode(command));
        }
    }

    @Test public void collaboratorMenusKeepSeparateOccurrenceIDs() {
        byte[] menu = new byte[0];
        var first = new PlaylistTagsProto.Entry("PL1", "itemA", "UTOZWO1rGzE");
        var second = new PlaylistTagsProto.Entry("PL1", "itemB", "UTOZWO1rGzE");
        byte[] markedFirst = PlaylistDisplay.markMenu(menu, first);
        byte[] markedSecond = PlaylistDisplay.markMenu(menu, second);
        assertEquals(first, PlaylistDisplay.menuEntry(markedFirst));
        assertEquals(second, PlaylistDisplay.menuEntry(markedSecond));
        assertNull(PlaylistDisplay.menuEntry(menu));
    }

    @Test public void repeatedRenderPreservesOtherFieldsAndOriginal() throws Exception {
        var bytes = new ByteArrayOutputStream();
        bytes.write(field(2, "original".getBytes()));
        bytes.write(field(3, "artist".getBytes()));
        bytes.write(field(4, new byte[]{8,1}));
        bytes.write(field(1, field(1, field(1, field(1, "old".getBytes())))));
        byte[] row = bytes.toByteArray();
        var replacement = new PlaylistDisplay.Track("song", "singer", "https://example.org/cover", 125);
        var result = new ProtoMessage(PlaylistDisplay.render(row, replacement));
        assertEquals("song", result.stringField(2));
        assertEquals("singer • 2:05", result.stringField(3));
        assertEquals(replacement.artwork(), result.messagePath(1,1,1).stringField(1));
        assertArrayEquals(new byte[]{8,1}, result.messageField(4).serializedBytes());
        assertEquals("original", new ProtoMessage(row).stringField(2));
    }
}
