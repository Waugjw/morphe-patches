package app.morphe.extension.music.patches;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

final class HistoryAccount {
    static String key(Object identity) throws Exception {
        if (identity == null) return null;
        Class<?> api = Class.forName("aacg");
        if (!Boolean.FALSE.equals(api.getMethod("h").invoke(identity))) return null;
        return key((String)api.getMethod("k").invoke(identity), (String)api.getMethod("l").invoke(identity),
                   (String)api.getMethod("i").invoke(identity), false);
    }

    static String key(String id, String page, String sync, boolean privateMode) throws Exception {
        if (privateMode || id == null || id.trim().isEmpty() || page == null ||
                sync == null || sync.trim().isEmpty()) return null;
        String scoped = id.length()+":"+id+page.length()+":"+page+sync;
        byte[] hash = MessageDigest.getInstance("SHA-256").digest(scoped.getBytes(StandardCharsets.UTF_8));
        StringBuilder key = new StringBuilder();
        for (byte b:hash) key.append(Integer.toHexString((b&255)+256).substring(1));
        return key.toString();
    }
}
