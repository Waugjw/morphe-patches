package app.morphe.extension.music.patches.smartdownloads;

import android.app.AlertDialog;
import android.content.Context;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.widget.EditText;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.ScheduledExecutorService;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

/** Manual test entry for the independent downloader and local playback. */
public final class PrivateTrackTrial {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private PrivateTrackTrial() {}

    public static List<String> playableTracks(Context screen, String scope, Supplier<String> active) {
        var storage = new PrivateTrackPlayback(screen, scope, active);
        List<String> playable = new ArrayList<>();
        try {
            for (String key : storage.tracks()) {
                try {
                    storage.prepareSavedAudio(key).release();
                    playable.add(key);
                } catch (Exception unavailable) { /* This row is not playable now. */ }
            }
        } catch (Exception unavailable) { /* No verified rows. */ }
        return playable;
    }

    public static void remove(Context screen, String scope, Supplier<String> active, String key) throws java.io.IOException {
        new PrivateTrackPlayback(screen, scope, active).removePrivateTrack(key);
    }

    public static void chooseSource(Context screen, String scope, Supplier<String> active, IntSupplier limit,
                                    ScheduledExecutorService worker) {
        EditText url = new EditText(screen);
        url.setSingleLine(true);
        url.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        url.setHint("https://…");
        new AlertDialog.Builder(screen)
                .setTitle("Thử tải một bài")
                .setMessage("Dán URL HTTPS trực tiếp của tệp âm thanh bạn được phép lưu ngoại tuyến.")
                .setView(url)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton("Tải thử", (dialog, button) -> {
                    String entered = url.getText().toString().trim();
                    Context app = screen.getApplicationContext();
                    if (entered.isEmpty() || !scope.equals(active.get()) || limit.getAsInt() <= 0) {
                        message(screen, "Hãy bật Tải xuống thông minh, chọn số bài và nhập URL.");
                        return;
                    }
                    worker.execute(() -> {
                        try {
                            if (!scope.equals(active.get()) || limit.getAsInt() <= 0) return;
                            if (PrivateTrackJob.enqueue(app,scope,entered)) {
                                message(app,"Đã xếp lịch tải nền. Bài sẽ hiện trong danh sách sau khi tải xong.");
                            } else {
                                message(app,"Đang có một yêu cầu tải nền hoặc Android chưa nhận lịch.");
                            }
                        } catch (IllegalArgumentException invalid) {
                            message(app,"Cần URL HTTPS trực tiếp, không chứa thông tin đăng nhập hoặc tham số.");
                        } catch (RuntimeException unavailable) {
                            message(app,"Không xếp được lịch tải nền.");
                        }
                    });
                }).show();
    }

    public static void play(Context screen, String scope, Supplier<String> active,
                            Executor worker, List<String> keys) {
        playNext(screen, scope, active, worker, List.copyOf(keys), 0);
    }

    private static void playNext(Context screen, String scope, Supplier<String> active,
                                 Executor worker, List<String> keys, int position) {
        if (position >= keys.size() || !scope.equals(active.get())) return;
        worker.execute(() -> {
            try {
                MediaPlayer player = new PrivateTrackPlayback(screen, scope, active)
                        .prepareSavedAudio(keys.get(position));
                MAIN.post(() -> showPlayer(screen, scope, active, player, position+1, keys.size(),
                        () -> playNext(screen, scope, active, worker, keys, position+1)));
            } catch (Exception unavailable) {
                message(screen, "Bỏ qua bản tải thử hiện chưa thể phát.");
                playNext(screen, scope, active, worker, keys, position+1);
            }
        });
    }

    @SuppressWarnings("deprecation")
    private static void showPlayer(Context screen, String scope, Supplier<String> active, MediaPlayer player,
                                   int position, int count, Runnable next) {
        if (!scope.equals(active.get())) {
            player.release();
            return;
        }
        AudioManager audio = (AudioManager) screen.getSystemService(Context.AUDIO_SERVICE);
        AlertDialog dialog = new AlertDialog.Builder(screen).setTitle("Đang phát bài "+position+"/"+count)
                .setNegativeButton("Dừng", null).create();
        AudioManager.OnAudioFocusChangeListener focus = change -> {
            if (change < 0) MAIN.post(dialog::dismiss);
        };
        Runnable verify = new Runnable() {
            @Override public void run() {
                if (!dialog.isShowing()) return;
                if (scope.equals(active.get())) MAIN.postDelayed(this, 500);
                else dialog.dismiss();
            }
        };
        dialog.setOnDismissListener(ignored -> {
            MAIN.removeCallbacks(verify);
            player.release();
            if (audio != null) audio.abandonAudioFocus(focus);
        });
        player.setOnCompletionListener(ignored -> {
            if (!dialog.isShowing()) return;
            dialog.dismiss();
            next.run();
        });
        player.setOnErrorListener((ignored, what, extra) -> {
            dialog.dismiss();
            message(screen, "Không phát được bài tải thử.");
            return true;
        });
        try {
            dialog.show();
            if (audio == null || audio.requestAudioFocus(focus, AudioManager.STREAM_MUSIC,
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                dialog.dismiss();
                return;
            }
            player.start();
            MAIN.postDelayed(verify, 500);
        } catch (RuntimeException unavailable) {
            if (dialog.isShowing()) dialog.dismiss();
            else player.release();
            message(screen, "Không phát được bài tải thử.");
        }
    }

    private static void message(Context screen, String text) {
        MAIN.post(() -> Toast.makeText(screen, text, Toast.LENGTH_SHORT).show());
    }
}
