package app.morphe.extension.music.patches.smartdownloads;

import android.content.Context;
import android.media.MediaPlayer;

import java.io.FileInputStream;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.file.Path;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

/** Android adapter for a single separately licensed track kept in app-private storage. */
final class PrivateTrackPlayback {
    private final Path directory;
    private final String accountScope;
    private final Supplier<String> activeScope;

    PrivateTrackPlayback(Context context, String accountScope, Supplier<String> activeScope) {
        if (accountScope == null || !accountScope.matches("[a-f0-9]{64}")) {
            throw new IllegalArgumentException("An opaque account scope is required");
        }
        this.accountScope = accountScope;
        this.activeScope = Objects.requireNonNull(activeScope);
        directory = new java.io.File(context.getApplicationInfo().dataDir, "no_backup").toPath()
                .resolve("morphe-sd2-private").resolve(accountScope);
    }

    private Path slot(String key) {
        if ("legacy".equals(key)) return directory;
        if (key == null || !key.matches("[0-9]{13}-[a-f0-9-]{36}")) {
            throw new IllegalArgumentException("Invalid private track key");
        }
        return directory.resolve(key);
    }

    List<String> tracks() throws IOException {
        if (!sessionCurrent()) throw new IOException("Account changed");
        List<String> tracks = new ArrayList<>();
        if (Files.isRegularFile(PrivateTrackStore.track(directory))) tracks.add("legacy");
        if (!Files.isDirectory(directory)) return tracks;
        try (var children = Files.list(directory)) {
            children.map(path -> path.getFileName().toString())
                    .filter(key -> key.matches("[0-9]{13}-[a-f0-9-]{36}"))
                    .filter(key -> Files.isRegularFile(PrivateTrackStore.track(slot(key))))
                    .sorted().forEach(tracks::add);
        }
        return tracks;
    }

    boolean hasSavedRequest(String key) {
        return sessionCurrent() && Files.isRegularFile(PrivateTrackStore.track(slot(key)));
    }

    boolean hasFreeSpace() {
        return directory.getParent().getParent().getParent().toFile().getUsableSpace() >= 500L * 1024 * 1024;
    }

    void removePrivateTrack(String key) throws IOException {
        if (!sessionCurrent()) throw new IOException("Account changed");
        Path slot = slot(key);
        Files.deleteIfExists(PrivateTrackStore.track(slot));
        if (!"legacy".equals(key)) Files.deleteIfExists(slot);
    }

    /**
     * Worker thread only. The caller must obtain a URL from a provider that explicitly
     * permits permanent offline storage and check download conditions before calling.
     */
    void saveAuthorizedAudio(URI source,String request) throws IOException, InterruptedException {
        if (!"https".equals(source.getScheme()) || source.getHost() == null || source.getUserInfo() != null) {
            throw new IOException("An HTTPS audio URL without credentials is required");
        }
        Path slot = slot(request);
        if (!sessionCurrent()) throw new IOException("Account changed");
        if (Files.isRegularFile(PrivateTrackStore.track(slot))) return;
        var connection = (HttpURLConnection) source.toURL().openConnection();
        try {
            PrivateTrackStore.save(slot, connection, this::sessionCurrent,
                    path -> prepareLocal(path).release());
        } finally {
            if (!Files.isRegularFile(PrivateTrackStore.track(slot))) Files.deleteIfExists(slot);
        }
    }

    /**
     * Prepares an offline source without starting playback or replacing the current player.
     * The caller owns the player and must release it, including when the account changes.
     */
    MediaPlayer prepareSavedAudio(String key) throws IOException {
        if (!sessionCurrent()) throw new IOException("Account changed");
        MediaPlayer player = prepareLocal(PrivateTrackStore.track(slot(key)));
        boolean returned = false;
        try {
            if (!sessionCurrent()) throw new IOException("Account changed");
            returned = true;
            return player;
        } finally {
            if (!returned) player.release();
        }
    }

    private boolean sessionCurrent() {
        return accountScope.equals(activeScope.get());
    }

    private static MediaPlayer prepareLocal(Path path) throws IOException {
        MediaPlayer player = new MediaPlayer();
        boolean prepared = false;
        try {
            try (var input = new FileInputStream(path.toFile())) {
                player.setDataSource(input.getFD());
            }
            player.prepare();
            prepared = true;
            return player;
        } finally {
            if (!prepared) player.release();
        }
    }
}
