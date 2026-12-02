package app.morphe.extension.music.patches;

import java.io.ByteArrayOutputStream;
import com.google.protobuf.CodedOutputStream;
import org.junit.Test;
import org.json.JSONObject;
import static org.junit.Assert.*;

public class PlaylistDisplayTest {
    static byte[] field(int tag, byte[] value) throws Exception {
        var bytes = new ByteArrayOutputStream();
        var out = CodedOutputStream.newInstance(bytes);
        out.writeByteArray(tag, value);
        out.flush();
        return bytes.toByteArray();
    }
    @Test public void approvedPlayerResponseDoesNotRequireThumbnail() throws Exception {
        String id = "bXJl5HbHfI0";
        JSONObject details = new JSONObject().put("videoId", id).put("title", "Title")
                .put("author", "Artist").put("lengthSeconds", "120");
        JSONObject status = new JSONObject().put("status", "OK");
        var response = new JSONObject().put("videoDetails", details).put("playabilityStatus", status);
        assertNull(PlaylistDisplay.failure(response, id));
        var track = PlaylistDisplay.metadata(response, id);
        assertEquals("Artist", track.artist());
        assertEquals(120, track.seconds());
        assertEquals("https://i.ytimg.com/vi/" + id + "/default.jpg", track.artwork());
        assertNotNull(PlaylistDisplay.failure(response, "UTOZWO1rGzE"));
        status.put("status", "LOGIN_REQUIRED");
        assertEquals("playability:LOGIN_REQUIRED", PlaylistDisplay.failure(response, id));
    }

    @Test public void webRefusalKeepsDecisionAndRedactsFreeText() throws Exception {
        var status = new JSONObject().put("status", "UNPLAYABLE");
        var response = new JSONObject().put("playabilityStatus", status);
        assertEquals("no reason supplied", PlaylistDisplay.reasonCategory(response));
        status.put("reason", "This video is not available on this app.");
        assertEquals("unavailable on this app", PlaylistDisplay.reasonCategory(response));
        status.put("reason", "Unrecognized private response detail");
        assertEquals("other server reason", PlaylistDisplay.reasonCategory(response));
        assertEquals("playability:UNPLAYABLE", PlaylistDisplay.failure(response, "BQqf7AuZpYM"));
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
