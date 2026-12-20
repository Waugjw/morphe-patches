/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.music.patches;

import static org.junit.Assert.assertEquals;

import com.google.protobuf.CodedOutputStream;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;

public class SmartDownloadHomeCandidatesTest {

    @Test
    public void keepsUniqueExplicitAudioTracksInHomeOrder() throws IOException {
        var page = new AndroidAutoBrowseResponseParser.HomePage(List.of(
                item("firstSong", 1, true, false),
                item("video", 2, true, false),
                item("untyped", 0, true, false),
                item("firstSong", 1, true, false),
                item("playlistChild", 1, false, false),
                item("browseCard", 1, true, true),
                item("nextSong", 1, true, false),
                item("lastSong", 1, true, false)), "");

        assertEquals(List.of("firstSong", "nextSong"),
                AndroidAutoBrowseResponseParser.homeSongVideoIds(page, 2));
        assertEquals(List.of(), AndroidAutoBrowseResponseParser.homeSongVideoIds(page, 0));
    }

    @Test
    public void skipsMalformedMetadataWithoutDroppingValidRows() throws IOException {
        var bad = new AndroidAutoBrowseResponseParser.BrowseItem(
                "bad", "", "", new byte[]{(byte) 0x80}, true, new byte[0]);
        var page = new AndroidAutoBrowseResponseParser.HomePage(
                List.of(bad, item("validSong", 1, true, false)), "");

        assertEquals(List.of("validSong"), AndroidAutoBrowseResponseParser.homeSongVideoIds(page, 10));
    }

    private static AndroidAutoBrowseResponseParser.BrowseItem item(
            String videoId, int musicType, boolean tapStartsPlayback, boolean browse) throws IOException {
        byte[] command = encode(out -> {
            if (browse) out.writeByteArray(AndroidAutoBrowseResponseParser.BROWSE, new byte[]{8, 1});
            out.writeByteArray(AndroidAutoBrowseResponseParser.WATCH, encode(watch -> {
                watch.writeString(1, videoId);
                if (musicType != 0) {
                    watch.writeByteArray(136_656_028, encode(configs ->
                            configs.writeByteArray(136_657_325, encode(config -> config.writeInt32(2, musicType)))));
                }
            }));
        });
        return new AndroidAutoBrowseResponseParser.BrowseItem(
                videoId, "", "", command, tapStartsPlayback, command);
    }

    @FunctionalInterface
    private interface Fields {
        void write(CodedOutputStream out) throws IOException;
    }

    private static byte[] encode(Fields fields) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        CodedOutputStream out = CodedOutputStream.newInstance(bytes);
        fields.write(out);
        out.flush();
        return bytes.toByteArray();
    }
}
