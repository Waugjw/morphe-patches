package app.morphe.extension.music.patches.smartdownloads;

import android.content.*;
import android.media.AudioManager;
import android.net.*;
import android.os.*;
import android.preference.*;

/** Additional constraints only. Google still owns selection, capacity, account and offline rights. */
@SuppressWarnings("deprecation")
public final class NativeConditions {
    private static final String FILE = "morphe_native_download_conditions";
    private static final String SCREEN = "morphe_music_smart_downloads_screen";
    private static final String[] KEYS = {"wifi", "idle", "charging", "battery", "cleanup"};
    private static final String[] LABELS = {
        "2.0 · Chỉ tải qua Wi-Fi", "2.0 · Chỉ khi tắt màn hình và không phát nhạc",
        "2.0 · Chỉ khi đang sạc", "2.0 · Tạm dừng khi pin dưới 20%",
        "1.0 · Cho phép tự dọn khi vượt hạn mức"
    };

    public static void attach(Preference status) {
        new Handler(Looper.getMainLooper()).post(() -> {
            PreferenceManager manager = status.getPreferenceManager();
            if (manager == null) return;
            Preference parent = manager.findPreference(SCREEN);
            if (!(parent instanceof PreferenceGroup)) return;
            PreferenceGroup group = (PreferenceGroup) parent;
            app.morphe.extension.music.patches.HistoryCheck.attach(group);
            Context context = status.getContext();
            SharedPreferences prefs = context.getSharedPreferences(FILE, 0);
            for (int i = 0; i < KEYS.length; i++) {
                String key = KEYS[i];
                String id = FILE + "_" + key;
                if (group.findPreference(id) != null) continue;
                CheckBoxPreference option = new CheckBoxPreference(context);
                option.setKey(id);
                option.setPersistent(false);
                option.setOrder(-100 + i);
                option.setTitle(LABELS[i]);
                if (i == 0) option.setSummary("Bật Tải thông minh và chọn số bài trong cài đặt tải xuống của YouTube Music.");
                if (i == 4) option.setSummary("Chỉ áp dụng cho bài do 1.0 quản lý. Không tự xóa theo ngày nghe cuối.");
                option.setChecked(prefs.getBoolean(key, false));
                option.setOnPreferenceChangeListener((p, value) -> {
                    prefs.edit().putBoolean(key, Boolean.TRUE.equals(value)).apply();
                    return true;
                });
                group.addPreference(option);
            }
        });
    }

    public static boolean cleanup(Context context) {
        return context != null && context.getSharedPreferences(FILE, 0).getBoolean("cleanup", false);
    }

    static boolean permits(int required, int satisfied) {
        return (required & satisfied) == required;
    }

    public static boolean allow(Context context) {
        try {
            SharedPreferences prefs = context.getSharedPreferences(FILE, 0);
            int required = 0, satisfied = 0;
            for (int i = 0; i < 4; i++) if (prefs.getBoolean(KEYS[i], false)) required |= 1 << i;
            if ((required & 1) != 0) {
                ConnectivityManager cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
                NetworkInfo net = cm.getActiveNetworkInfo();
                if (net != null && net.isConnected() && net.getType() == ConnectivityManager.TYPE_WIFI) satisfied |= 1;
            }
            if ((required & 2) != 0) {
                PowerManager power = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
                AudioManager audio = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
                if (!power.isScreenOn() && !audio.isMusicActive() && audio.getMode() == AudioManager.MODE_NORMAL) satisfied |= 2;
            }
            if ((required & 12) != 0) {
                Intent battery = context.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
                if (battery != null) {
                    int status = battery.getIntExtra("status", -1);
                    if (status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL) satisfied |= 4;
                    int level = battery.getIntExtra("level", -1), scale = battery.getIntExtra("scale", -1);
                    if (scale > 0 && level * 5 >= scale) satisfied |= 8;
                }
            }
            boolean allowed = permits(required, satisfied);
            android.util.Log.d("MorpheNativeSD", allowed ? "Native checks pending" : "Deferred by local conditions");
            return allowed;
        } catch (RuntimeException ex) {
            android.util.Log.w("MorpheNativeSD", "Cannot read local conditions", ex);
            return false;
        }
    }
}
