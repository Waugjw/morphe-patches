package app.morphe.extension.music.patches;

import android.util.Log;
import app.morphe.extension.shared.Logger;
import java.util.LinkedHashSet;

/** One bounded session. Only fixed labels, masked IDs and native enum names enter the log. */
final class HistoryLog {
    private static final String TAG="MorpheSD2";
    private static final LinkedHashSet<String> seen=new LinkedHashSet<>();
    private static int serial;
    private static boolean active;
    static synchronized void enable(boolean on) {
        if(on) { seen.clear(); serial++; active=true; event("ARMED one_track native_refresh_once"); }
        else { event("OFF"); active=false; seen.clear(); }
    }
    static String mask(String id) {
        return id!=null && id.matches("[a-zA-Z0-9_-]{11}") ? id.substring(0,2)+"*******"+id.substring(9) : "hidden";
    }
    static String code(String value) {
        if(value==null) return "UNKNOWN";
        return value.matches("(TRANSFER_(STATE|FAILURE_REASON)_|ERROR_)[A-Z_]{1,64}|PLAYABLE|DELETED|CANDIDATE|TRANSFER_[A-Z_]{1,48}")
                ? value : "UNKNOWN";
    }
    static synchronized void event(String line) {
        if(!active || line.length()>380 || seen.size()>=40 || !seen.add(line)) return;
        String text="trial="+serial+" time_ms="+System.currentTimeMillis()+" "+line;
        try { Log.i(TAG,text); } catch(RuntimeException ignored) {}
        try {
            if(Logger.isDebugEnabled()) Logger.printDebug(()->"["+TAG+"] "+text);
        } catch(RuntimeException | LinkageError ignored) {}
    }
    static String reason(String status) {
        switch(status) {
            case "ERROR_POLICY": return "native_policy_restriction";
            case "ERROR_NOT_PLAYABLE": return "native_not_playable";
            case "ERROR_EXPIRED": case "ERROR_EXPIRED_RENTAL": return "offline_right_expired";
            case "ERROR_NETWORK": return "network_error";
            case "ERROR_DISK": case "ERROR_DISK_SD_CARD": return "storage_error";
            case "TRANSFER_FAILURE_REASON_SERVER": return "native_server_failure_no_HTTP_detail";
            default: return "native_error_no_safe_detail";
        }
    }
}
