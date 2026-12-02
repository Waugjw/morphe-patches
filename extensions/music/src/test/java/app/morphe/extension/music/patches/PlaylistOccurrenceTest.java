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
