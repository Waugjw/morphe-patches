package app.morphe.extension.music.patches;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

/** Versioned metadata for one saved source/target pair. No network access. */
final class ReplacementMetadata {
    private ReplacementMetadata() {}

    static boolean valid(PlaylistDisplay.Track track) {
        return track != null && text(track.title(), 4096) && text(track.artist(), 4096)
                && artwork(track.artwork()) && track.seconds() > 0;
    }

    private static boolean text(String text, int max) {
        return text != null && !text.isBlank() && text.length() <= max;
    }

    static boolean artwork(String url) {
        if (!text(url, 4096)) return false;
        try {
            URI uri = URI.create(url);
            return "https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null
                    && uri.getUserInfo() == null;
        } catch (IllegalArgumentException ex) { return false; }
    }

    private static String pack(String value) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }

    private static String unpack(String value) {
        return new String(Base64.getUrlDecoder().decode(value), StandardCharsets.UTF_8);
    }

    static String encode(String target, PlaylistDisplay.Track track) {
        if (!GlobalSongMappings.validId(target) || !valid(track)) return null;
        return "1." + target + "." + pack(track.title()) + "." + pack(track.artist()) + "."
                + pack(track.artwork()) + "." + track.seconds();
    }

    static PlaylistDisplay.Track decode(String target, String saved) {
        if (!GlobalSongMappings.validId(target) || saved == null || saved.length() > 70_000) return null;
        try {
            String[] fields = saved.split("\\.", -1);
            if (fields.length != 6 || !"1".equals(fields[0]) || !target.equals(fields[1])) return null;
            var track = new PlaylistDisplay.Track(unpack(fields[2]), unpack(fields[3]),
                    unpack(fields[4]), Long.parseLong(fields[5]));
            return valid(track) ? track : null;
        } catch (IllegalArgumentException malformed) { return null; }
    }
}
