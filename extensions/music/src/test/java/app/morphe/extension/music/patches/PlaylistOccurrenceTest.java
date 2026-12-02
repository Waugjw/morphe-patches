package app.morphe.extension.music.patches;

import java.io.ByteArrayOutputStream;
import com.google.protobuf.CodedOutputStream;
import org.junit.Test;
import static org.junit.Assert.*;

public final class PlaylistOccurrenceTest {
    private static byte[] endpoint(String playlist, String occurrence) throws Exception {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        var fields = CodedOutputStream.newInstance(body);
        fields.writeString(1, "UTOZWO1rGzE");
        fields.writeString(2, playlist);
        fields.writeString(13, occurrence);
        fields.flush();
        ByteArrayOutputStream menu = new ByteArrayOutputStream();
        var command = CodedOutputStream.newInstance(menu);
        command.writeByteArray(48687757, body.toByteArray());
        command.flush();
        return menu.toByteArray();
    }

    private static byte[] message(int field, byte[] value) throws Exception {
        var bytes = new ByteArrayOutputStream();
        var output = CodedOutputStream.newInstance(bytes);
        output.writeByteArray(field, value);
        output.flush();
        return bytes.toByteArray();
    }

    private static byte[] edit(String occurrence, String video, int action) throws Exception {
        var actionBytes = new ByteArrayOutputStream();
        var actionFields = CodedOutputStream.newInstance(actionBytes);
        actionFields.writeString(3, occurrence);
        actionFields.writeInt32(6, action);
        actionFields.writeString(17, video);
        actionFields.flush();

        var editBytes = new ByteArrayOutputStream();
        var editFields = CodedOutputStream.newInstance(editBytes);
        editFields.writeString(1, "PL1");
        editFields.writeByteArray(2, actionBytes.toByteArray());
        editFields.flush();
        return message(66_441_155, message(3, message(60_666_189, editBytes.toByteArray())));
    }

    @Test public void flyoutUsesVerifiedOccurrenceFromRemoveAction() throws Exception {
        var menu = new ByteArrayOutputStream();
        menu.write(message(1, endpoint("PL1", "")));
        menu.write(message(1, edit("row1", "UTOZWO1rGzE", 2)));
        assertNull(PlaylistTagsProto.entry(menu.toByteArray()));
        assertEquals(PlaylistTagsProto.entry(endpoint("PL1", "row1")),
                PlaylistTagsProto.menuEntry(menu.toByteArray()));
        assertNull(PlaylistTagsProto.menuEntry(edit("", "UTOZWO1rGzE", 2)));
        assertNull(PlaylistTagsProto.menuEntry(edit("row1", "", 2)));
        assertNull(PlaylistTagsProto.menuEntry(edit("row1", "UTOZWO1rGzE", 18)));
        menu.write(message(1, edit("row2", "UTOZWO1rGzE", 2)));
        assertNull(PlaylistTagsProto.menuEntry(menu.toByteArray()));
    }

    @Test public void duplicatesAndPlaylistBoundaries() throws Exception {
        var a = PlaylistTagsProto.entry(endpoint("PL1", "row1"));
        assertNotNull(a);
        assertNotEquals(a, PlaylistTagsProto.entry(endpoint("PL1", "row2")));
        assertNotEquals(a, PlaylistTagsProto.entry(endpoint("PL2", "row1")));
        assertNull(PlaylistTagsProto.entry(endpoint("PL1", "")));
        ByteArrayOutputStream ambiguous = new ByteArrayOutputStream();
        ambiguous.write(endpoint("PL1", "row1"));
        ambiguous.write(endpoint("PL2", "row1"));
        assertNull(PlaylistTagsProto.entry(ambiguous.toByteArray()));
    }
}
