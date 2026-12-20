package app.morphe.extension.music.patches;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;

/** File-backed hash chains. Unlink immediately so process exit also discards the index. */
final class HistoryIndex implements Closeable {
    private final RandomAccessFile data;
    private final long[] heads = new long[8192];
    private final MessageDigest digest;
    private final byte[] salt = new byte[16];

    HistoryIndex(File dir) throws Exception {
        digest = MessageDigest.getInstance("SHA-256");
        new SecureRandom().nextBytes(salt);
        File file = File.createTempFile("hc2-", ".tmp", dir);
        data = new RandomAccessFile(file, "rw");
        if (!file.delete()) {
            data.close();
            throw new IOException("Temporary index unavailable");
        }
    }

    // Returns previous metadata bits, or -1 for a new key. No identifiers on disk.
    int put(char kind, String value, int bits) throws IOException {
        digest.update(salt);
        digest.update((byte)kind);
        byte[] key = digest.digest(value.getBytes(StandardCharsets.UTF_8));
        int bucket = ((key[0]&31)<<8) | (key[1]&255);
        byte[] stored = new byte[32];
        for (long pos=heads[bucket]; pos!=0;) {
            data.seek(pos-1);
            pos=data.readLong();
            data.readFully(stored);
            if (Arrays.equals(key,stored)) {
                int old=data.readUnsignedByte();
                if ((old|bits)!=old) {
                    data.seek(data.getFilePointer()-1);
                    data.writeByte(old|bits);
                }
                return old;
            }
        }
        long end=data.length();
        data.seek(end);
        data.writeLong(heads[bucket]);
        data.write(key);
        data.writeByte(bits);
        heads[bucket]=end+1;
        return -1;
    }

    public void close() throws IOException { data.close(); }
}
