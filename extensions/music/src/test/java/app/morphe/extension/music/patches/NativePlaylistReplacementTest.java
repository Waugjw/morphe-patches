package app.morphe.extension.music.patches;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;

import com.google.protobuf.CodedOutputStream;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

public class NativePlaylistReplacementTest {
    private static final String A = "UTOZWO1rGzE";
    private static final String B = "bXJl5HbHfI0";
    private static final String C = "yfgu1ZJEDR4";
    private static final String PLAYLIST = "PL123";
    private static final int WATCH = 48_687_757;
    private static final int VIDEO = 51_779_701;
    private static final int[] PANEL = {7, 125_354_411, 7, 91_700_600, 1, 58_174_010, 4,
            278_751_218, 1, 50_631_000};

    @Test
    public void rewriteKeepsDuplicatesInPlaceAndUsesOriginalIdentityOnTheNextPass() throws Exception {
        byte[] selected = row(A, 2, "first", true);
        byte[] duplicate = row(A, 2, "second", false);
        byte[] originalB = row(B, 2, "third", false);
        byte[] targetB = row(B, 1, "", false);
        byte[] targetC = row(C, 2, "", false);
        byte[] response = response(selected, duplicate, originalB);

        var rewritten = NativePlaylistReplacement.rewriteResponse(response, entry ->
                selection(A.equals(entry.video()) ? B : C, A.equals(entry.video()) ? targetB : targetC));
        var rows = new ProtoMessage(rewritten).messagePath(PANEL).repeatedMessageField(2);
        assertEquals(3, rows.size());
        assertEquals(A, rows.get(0).messageField(VIDEO).stringField(10));
        var second = rows.get(1).messageField(VIDEO);
        assertEquals(B, second.stringField(10));
        assertEquals(1, second.messagePath(7, WATCH, 136_656_028, 136_657_325).varintField(2));
        assertEquals(new PlaylistTagsProto.Entry(PLAYLIST, "second", A),
                NativePlaylistReplacement.sourceOf(second.serializedBytes()));
        assertEquals(C, rows.get(2).messageField(VIDEO).stringField(10));
        assertSame(rewritten, NativePlaylistReplacement.rewriteResponse(rewritten, entry ->
                selection(A.equals(entry.video()) ? B : C, A.equals(entry.video()) ? targetB : targetC)));
    }

    @Test
    public void audioIsReplaceableButMismatchedOccurrencesArePassedThrough() throws Exception {
        byte[] audio = row(A, 1, "second", false);
        byte[] response = response(row(A, 2, "first", true), audio);
        byte[] target = row(B, 1, "", false);
        byte[] rewritten = NativePlaylistReplacement.rewriteResponse(response, key -> selection(B, target));
        assertEquals(B, new ProtoMessage(rewritten).messagePath(PANEL).repeatedMessageField(2)
                .get(1).messageField(VIDEO).stringField(10));
        assertSame(audio, NativePlaylistReplacement.replaceRow(audio, target,
                new PlaylistTagsProto.Entry(PLAYLIST, "other", A)));
    }

    @Test
    public void nativeAudioRowKeepsSourceMenuIdentityAcrossCopies() throws Exception {
        byte[] targetMenu = field(new byte[0], 1, field(new byte[0], 66_441_108,
                field(new byte[0], 3, app.morphe.extension.music.patches.jam.QueueCommand.encode(B, true))));
        byte[] target = field(row(B, 1, "", false), 19, field(new byte[0], 66_439_850, targetMenu));
        var source = new PlaylistTagsProto.Entry(PLAYLIST, "second", A);
        byte[] replaced = NativePlaylistReplacement.replaceRow(row(A, 2, "second", false), target, source);
        byte[] menu = new ProtoMessage(replaced.clone()).messagePath(19, 66_439_850).serializedBytes();
        assertEquals(source, PlaylistDisplay.menuEntry(menu));
        assertEquals(1, new ProtoMessage(replaced).messagePath(7, WATCH, 136_656_028, 136_657_325).varintField(2));
        assertEquals(source, NativePlaylistReplacement.sourceOf(replaced));
    }

    @Test
    public void everyOriginalTypeAndAbsentTypeCanBeReplacedWithoutMovingTheOccurrence() throws Exception {
        byte[] target = row(B, 1, "", false);
        for (int type = 0; type <= 10; type++) {
            byte[] source = row(A, type, "second", false);
            if (type == 10) source = PlaylistDisplay.path(source,
                    watch -> NativePlaylistReplacement.without(watch, 136_656_028), 7, WATCH);
            var key = new PlaylistTagsProto.Entry(PLAYLIST, "second", A);
            byte[] replaced = NativePlaylistReplacement.replaceRow(source, target, key);
            assertEquals(B, new ProtoMessage(replaced).stringField(10));
            assertEquals("second", new ProtoMessage(replaced).stringField(26));
            assertEquals(key, NativePlaylistReplacement.sourceOf(replaced));
        }
    }

    @Test public void watchNextSelectsExactTappedOccurrenceAndAbsoluteIndex() throws Exception {
        byte[] first = row(C, 1, "first", true);
        byte[] tapped = PlaylistDisplay.path(row(A, 2, "tap", false),
                watch -> integer(watch, 3, 37), 7, WATCH);
        byte[] other = row(A, 2, "duplicate-song", false);
        byte[] target = row(B, 1, "", false);
        var lookup = (java.util.function.Function<PlaylistTagsProto.Entry, PlaylistMappings.Selection>)
                key -> A.equals(key.video()) ? selection(B, target) : null;
        byte[] input = currentB(response(first, other, tapped));
        byte[] result = NativePlaylistReplacement.rewriteResponse(input, lookup);
        var rows = new ProtoMessage(result).messagePath(PANEL).repeatedMessageField(2);
        assertEquals(3, rows.size());
        assertEquals(0, rows.get(0).messageField(VIDEO).varintField(6));
        assertEquals(0, rows.get(1).messageField(VIDEO).varintField(6));
        var active = rows.get(2).messageField(VIDEO);
        assertEquals(1, active.varintField(6));
        assertEquals(B, active.stringField(10));
        assertEquals("tap", active.stringField(26));
        assertEquals(37, new ProtoMessage(result).messagePath(9, WATCH).varintField(3));
        assertSame(result, NativePlaylistReplacement.rewriteResponse(result, lookup));
        for (byte[] ambiguous : new byte[][]{response(first, other), response(first, tapped, tapped),
                response(first, row(A, 1, "tap", false))}) {
            byte[] untouchedSelection = NativePlaylistReplacement.rewriteResponse(currentB(ambiguous), lookup);
            assertEquals(0, new ProtoMessage(untouchedSelection).messagePath(9, WATCH).varintField(3));
            assertEquals(1, new ProtoMessage(untouchedSelection).messagePath(PANEL).repeatedMessageField(2)
                    .get(0).messageField(VIDEO).varintField(6));
        }
    }

    private static byte[] currentB(byte[] response) {
        byte[] current = text(text(text(new byte[0], 1, B), 2, PLAYLIST), 13, "tap");
        return PlaylistDisplay.path(response, old -> integer(current, 3, 0), 9, WATCH);
    }

    private static byte[] integer(byte[] bytes, int field, int value) {
        var buffer = new ByteArrayOutputStream();
        buffer.write(bytes, 0, bytes.length);
        var out = CodedOutputStream.newInstance(buffer);
        try {
            out.writeUInt32(field, value);
            out.flush();
        } catch (java.io.IOException impossible) { throw new AssertionError(impossible); }
        return buffer.toByteArray();
    }

    private static PlaylistMappings.Selection selection(String id, byte[] row) {
        return new PlaylistMappings.Selection(id, new PlaylistDisplay.Track("title", "artist", "artwork", 60), row);
    }

    private static byte[] response(byte[]... rows) {
        byte[] panel = text(new byte[0], 5, PLAYLIST);
        for (byte[] row : rows) panel = field(panel, 2, field(new byte[0], VIDEO, row));
        for (int i = PANEL.length - 1; i >= 0; i--) panel = field(new byte[0], PANEL[i], panel);
        byte[] playing = text(text(new byte[0], 1, A), 13, "first");
        return field(panel, 9, field(new byte[0], WATCH, playing));
    }

    private static byte[] row(String id, int type, String occurrence, boolean selected) throws Exception {
        byte[] configs = field(new byte[0], 136_657_325, new byte[]{16, (byte) type});
        byte[] watch = field(text(new byte[0], 1, id), 136_656_028, configs);
        if (!occurrence.isEmpty()) watch = text(text(watch, 2, PLAYLIST), 13, occurrence);
        byte[] row = field(text(new byte[0], 10, id), 7, field(new byte[0], WATCH, watch));
        if (!occurrence.isEmpty()) row = text(row, 26, occurrence);
        if (!selected) return row;
        var buffer = new ByteArrayOutputStream();
        buffer.write(row);
        var output = CodedOutputStream.newInstance(buffer);
        output.writeBool(6, true);
        output.flush();
        return buffer.toByteArray();
    }

    private static byte[] text(byte[] data, int field, String value) {
        return field(data, field, value.getBytes(StandardCharsets.UTF_8));
    }

    private static byte[] field(byte[] data, int field, byte[] value) {
        return NativePlaylistReplacement.appendBytes(data, field, value);
    }
}
