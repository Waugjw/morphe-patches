package app.morphe.extension.music.patches.smartdownloads;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.BooleanSupplier;

/** A single slot for media whose source permits permanent offline storage. */
final class PrivateTrackStore {
    private static final long MAX_BYTES = 32L * 1024 * 1024;

    interface Validator {
        void validate(Path file) throws IOException, InterruptedException;
    }

    private PrivateTrackStore() {}

    static Path track(Path directory) {
        return directory.resolve("track.audio");
    }

    static Path save(Path directory, HttpURLConnection connection, BooleanSupplier sessionCurrent,
                     Validator validator) throws IOException, InterruptedException {
        try {
            checkSession(sessionCurrent);
            Files.createDirectories(directory);
            Path track = track(directory);
            if (Files.exists(track)) throw new IOException("The private slot already contains a track");
            Path pending = Files.createTempFile(directory, "track-", ".partial");
            try {
                download(connection, pending, sessionCurrent);
                checkSession(sessionCurrent);
                validator.validate(pending);
                checkSession(sessionCurrent);
                // Same filesystem, atomic publication, and never replace an existing track.
                Files.createLink(track, pending);
                return track;
            } finally {
                Files.deleteIfExists(pending);
            }
        } finally {
            connection.disconnect();
        }
    }

    private static void checkSession(BooleanSupplier sessionCurrent) throws IOException {
        if (Thread.currentThread().isInterrupted() || !sessionCurrent.getAsBoolean()) {
            throw new IOException("Download stopped because the session ended or the task was cancelled");
        }
    }

    private static void download(HttpURLConnection connection, Path pending,
                                 BooleanSupplier sessionCurrent) throws IOException {
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(5000);
        connection.setReadTimeout(5000);
        int status = connection.getResponseCode();
        if (status != 200) throw new IOException("Audio request failed with HTTP " + status);
        String type = connection.getContentType();
        if (type == null || !type.startsWith("audio/")) throw new IOException("Response is not audio");
        long expected = connection.getContentLengthLong();
        if (expected <= 0 || expected > MAX_BYTES) throw new IOException("Missing or invalid audio length");
        try (var input = connection.getInputStream(); var output = Files.newOutputStream(pending)) {
            byte[] buffer = new byte[32768];
            long count = 0;
            int read;
            while ((read = input.read(buffer)) != -1) {
                checkSession(sessionCurrent);
                count += read;
                if (count > expected) throw new IOException("Audio exceeded its declared length");
                output.write(buffer, 0, read);
            }
            if (count != expected) throw new IOException("Incomplete audio transfer");
        }
    }
}
