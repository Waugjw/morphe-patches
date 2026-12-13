/*
 * Copyright 2026 Morphe.
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */
package app.morphe.extension.music.patches;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import app.morphe.extension.music.patches.PlaylistTagsProto.Entry;

/** Local occurrence identity is separate from every media video ID. */
final class OccurrenceReplacement {
    static final int COMMAND_SOURCE = 500_000_045;
    private static final int ORIGINAL_ROW = 500_000_046;
    private static final int WATCH = 48_687_757;
    private static final String PREFIX = "occ:";

    static boolean valid(String playlist, String occurrence) {
        return playlist != null && playlist.startsWith("PL") && PlaylistTagsProto.isPlaylistId(playlist)
                && occurrence != null && !occurrence.trim().isEmpty()
                && occurrence.getBytes(StandardCharsets.UTF_8).length <= 256;
    }

    static String key(String playlist, String occurrence) {
        if (!valid(playlist, occurrence)) return "";
        var encoder = Base64.getUrlEncoder().withoutPadding();
        return PREFIX + encoder.encodeToString(playlist.getBytes(StandardCharsets.UTF_8)) + "."
                + encoder.encodeToString(occurrence.getBytes(StandardCharsets.UTF_8));
    }

    static Entry source(String key) {
        if (key == null || !key.startsWith(PREFIX) || key.length() > 1024) return null;
        try {
            String[] parts = key.substring(PREFIX.length()).split("\\.", -1);
            if (parts.length != 2) return null;
            String playlist = new String(Base64.getUrlDecoder().decode(parts[0]), StandardCharsets.UTF_8);
            String occurrence = new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8);
            return key.equals(key(playlist, occurrence)) ? new Entry(playlist, occurrence, "") : null;
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    static Entry commandSource(byte[] command) {
        if (!ReplacementPlayback.supported()) return null;
        var message = new ProtoMessage(command);
        var source = message.messageField(COMMAND_SOURCE);
        String playlist = source.stringField(1), occurrence = source.stringField(2);
        if (valid(playlist, occurrence)) return new Entry(playlist, occurrence, "");
        var watch = message.messageField(WATCH);
        playlist = watch.stringField(2); occurrence = watch.stringField(13);
        return watch.stringField(1).isEmpty() && valid(playlist, occurrence)
                ? new Entry(playlist, occurrence, "") : null;
    }

    static byte[] rememberRow(byte[] rendered, byte[] original, Entry source) {
        byte[] marker = PlaylistDisplay.append(PlaylistDisplay.append(new byte[0], 1,
                PlaylistDisplay.utf8(source.playlist())), 2, PlaylistDisplay.utf8(source.occurrence()));
        marker = PlaylistDisplay.append(marker, 3, PlaylistDisplay.without(original, ORIGINAL_ROW));
        return PlaylistDisplay.append(PlaylistDisplay.without(rendered, ORIGINAL_ROW), ORIGINAL_ROW, marker);
    }

    static Entry rememberedSource(byte[] rendered) {
        var marker = new ProtoMessage(rendered).messageField(ORIGINAL_ROW);
        String playlist = marker.stringField(1), occurrence = marker.stringField(2);
        byte[] original = marker.messageField(3).serializedBytes();
        if (!valid(playlist, occurrence) || original.length == 0 || original.length > 128 * 1024) return null;
        var source = new ProtoMessage(original);
        return source.varintField(20) == 2 && occurrence.equals(source.messageField(12).stringField(1))
                && occurrence.equals(new ProtoMessage(rendered).messageField(12).stringField(1))
                ? new Entry(playlist, occurrence, "") : null;
    }

    static byte[] originalRow(byte[] rendered) {
        return rememberedSource(rendered) == null ? null
                : new ProtoMessage(rendered).messagePath(ORIGINAL_ROW, 3).serializedBytes();
    }

    /** B is the media command; the independent marker only carries local playlist provenance. */
    static byte[] navigation(byte[] targetRenderer, Entry source) {
        byte[] command = PlaylistDisplay.append(new byte[0], WATCH,
                PlaylistTrackTapPatch.replacementWatchEndpoint(targetRenderer));
        byte[] key = PlaylistDisplay.append(PlaylistDisplay.append(new byte[0], 1,
                PlaylistDisplay.utf8(source.playlist())), 2, PlaylistDisplay.utf8(source.occurrence()));
        return PlaylistDisplay.append(command, COMMAND_SOURCE, key);
    }

    /** A valid native Next request for the source playlist, containing no invented video ID. */
    static byte[] playlistWatch(Entry source) {
        return PlaylistDisplay.append(PlaylistDisplay.append(new byte[0], 2,
                PlaylistDisplay.utf8(source.playlist())), 13, PlaylistDisplay.utf8(source.occurrence()));
    }
}
