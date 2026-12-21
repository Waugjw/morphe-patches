package app.morphe.extension.music.patches.smartdownloads;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.file.Path;

public final class PrivateTrack {
    public static void main(String[] args) throws Exception {
        URI source = URI.create(args[1]);
        if (!"http".equals(source.getScheme()) || !"127.0.0.1".equals(source.getHost())) {
            throw new IOException("The test runner requires a loopback fixture");
        }
        var connection = (HttpURLConnection) source.toURL().openConnection();
        boolean[] active = {true};
        PrivateTrackStore.save(Path.of(args[0]), connection, () -> active[0], path -> {
            decode(path);
            if (args.length == 3 && args[2].equals("end-session")) active[0] = false;
        });
    }

    private static void decode(Path file) throws IOException, InterruptedException {
        // Limit FFmpeg to local-file inputs and require an audio stream that decodes.
        Process decoder = new ProcessBuilder("ffmpeg", "-nostdin", "-v", "error", "-xerror",
                "-protocol_whitelist", "file", "-i", file.toString(), "-map", "0:a:0",
                "-f", "null", "-").inheritIO().start();
        try {
            if (!decoder.waitFor(15, java.util.concurrent.TimeUnit.SECONDS) || decoder.exitValue() != 0) {
                throw new IOException("Audio decode failed");
            }
        } finally {
            if (decoder.isAlive()) decoder.destroyForcibly();
        }
    }
}
