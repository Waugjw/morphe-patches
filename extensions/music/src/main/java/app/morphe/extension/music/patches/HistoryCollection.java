package app.morphe.extension.music.patches;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;


/** A private index of SD2 downloads, without ownership of their audio files. */
final class HistoryCollection {
    private static final int MAX_ENTRIES = 1024;
    private static final int MAX_BYTES = MAX_ENTRIES * 12;

    private HistoryCollection() {}

    static String label(String title,String artist,int position) {
        String name=title==null || title.trim().isEmpty() ? "Bài tải xuống "+position : title.trim();
        return artist==null || artist.trim().isEmpty() ? name : name+" · "+artist.trim();
    }

    static List<String> playbackOrder(List<String> keys, boolean shuffle, java.util.Random random) {
        List<String> result=new ArrayList<>(new LinkedHashSet<>(keys));
        if(shuffle) java.util.Collections.shuffle(result,random);
        return result;
    }

    private static Path file(File directory, String account) {
        if (account == null || !account.matches("[0-9a-f]{64}")) throw new IllegalArgumentException();
        return directory.toPath().resolve("morphe-sd2-downloads-" + account);
    }

    static synchronized List<String> read(File directory, String account) throws IOException {
        try (var input = Files.newInputStream(file(directory, account))) {
            byte[] data = new byte[MAX_BYTES + 1];
            int size = 0;
            while (size < data.length) {
                int count = input.read(data, size, data.length - size);
                if (count == -1) break;
                size += count;
            }
            if (size > MAX_BYTES) throw new IOException("Invalid download index");
            Set<String> ids = new LinkedHashSet<>();
            for (String id : new String(data, 0, size, StandardCharsets.US_ASCII).split("\n")) {
                if (id.matches("[a-zA-Z0-9_-]{11}")) ids.add(id);
            }
            return new ArrayList<>(ids);
        } catch (NoSuchFileException missing) {
            return List.of();
        }
    }

    static synchronized void add(File directory, String account, String id) throws IOException {
        if (!id.matches("[a-zA-Z0-9_-]{11}")) return;
        List<String> ids = new ArrayList<>(read(directory, account));
        if (ids.contains(id) || ids.size() >= MAX_ENTRIES) return;
        ids.add(id);
        write(directory,account,ids);
    }

    static synchronized void remove(File directory,String account,String id) throws IOException {
        List<String> ids=new ArrayList<>(read(directory,account));
        if(ids.remove(id)) write(directory,account,ids);
    }

    private static void write(File directory,String account,List<String> ids) throws IOException {
        Path index = file(directory, account);
        Files.createDirectories(index.getParent());
        Path pending = Files.createTempFile(index.getParent(), "morphe-sd2-index-", ".partial");
        try {
            Files.write(pending, (String.join("\n", ids) + "\n").getBytes(StandardCharsets.US_ASCII));
            Files.move(pending, index, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(pending);
        }
    }
}
