package app.morphe.extension.music.patches.smartdownloads;

import java.net.URI;
import java.util.concurrent.TimeUnit;

public final class PrivateTrackJobPolicy {
    public enum Decision { RUN, WAIT, STOP }
    private static final long MAX_AGE = TimeUnit.HOURS.toMillis(12);

    private PrivateTrackJobPolicy() {}

    public static Decision check(long age, String account, String active, int slots) {
        if (age < 0 || age >= MAX_AGE || account == null) return Decision.STOP;
        if (active == null) return Decision.WAIT;
        if (!account.equals(active) || slots == 0) return Decision.STOP;
        return slots < 0 ? Decision.WAIT : Decision.RUN;
    }

    public static URI source(String url) {
        URI uri = URI.create(url);
        if (!"https".equals(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null
                || uri.getRawQuery() != null || uri.getRawFragment() != null) {
            throw new IllegalArgumentException("A public HTTPS audio URL is required");
        }
        return uri;
    }
}
