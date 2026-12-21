package app.morphe.extension.music.patches.smartdownloads;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.os.PersistableBundle;
import android.util.Log;

import java.io.IOException;
import java.net.URI;
import java.util.UUID;

import app.morphe.extension.music.patches.HistorySync;

/** Schedules one explicitly authorized public audio URL without holding an Activity open. */
public final class PrivateTrackJob extends JobService {
    private static final String LOG_TAG = "MorpheSD2Job";
    private static final int JOB_ID = 0x53443201;
    private final Handler main = new Handler(Looper.getMainLooper());
    private Thread running;

    static synchronized boolean enqueue(Context app, String account, String url) {
        URI source = PrivateTrackJobPolicy.source(url);
        JobScheduler scheduler = (JobScheduler) app.getSystemService("jobscheduler");
        if (scheduler == null || scheduler.getPendingJob(JOB_ID) != null) return false;
        PersistableBundle extras = new PersistableBundle();
        extras.putString("scope", account);
        extras.putString("source", source.toASCIIString());
        long now = System.currentTimeMillis();
        extras.putLong("created", now);
        extras.putString("request", now + "-" + UUID.randomUUID());
        SharedPreferences conditions = app.getSharedPreferences("morphe_native_download_conditions", 0);
        JobInfo info = new JobInfo.Builder(JOB_ID, new ComponentName(app, PrivateTrackJob.class))
                .setExtras(extras)
                .setRequiredNetworkType(conditions.getBoolean("wifi", false)
                        ? JobInfo.NETWORK_TYPE_UNMETERED : JobInfo.NETWORK_TYPE_ANY)
                .setRequiresCharging(conditions.getBoolean("charging", false))
                .setRequiresBatteryNotLow(conditions.getBoolean("battery", false))
                .setRequiresDeviceIdle(conditions.getBoolean("idle", false))
                .setRequiresStorageNotLow(true)
                .build();
        boolean accepted = scheduler.schedule(info) == JobScheduler.RESULT_SUCCESS;
        event(accepted ? "scheduled" : "scheduler_rejected");
        return accepted;
    }

    @Override
    public boolean onStartJob(JobParameters params) {
        if (running != null) running.interrupt();
        event("started");
        running = new Thread(() -> {
            Thread task = Thread.currentThread();
            boolean retry = false;
            try {
                retry = runDownload(params.getExtras());
            } finally {
                boolean reschedule = retry;
                main.post(() -> {
                    if (running != task) return;
                    running = null;
                    jobFinished(params, reschedule);
                });
            }
        }, "SD2 private audio");
        running.start();
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        Thread task = running;
        running = null;
        if (task != null) task.interrupt();
        return outcome(true,"stopped_by_android");
    }

    private boolean runDownload(PersistableBundle request) {
        try {
            long age = System.currentTimeMillis() - request.getLong("created");
            String account = request.getString("scope");
            String active = HistorySync.activeCollectionAccount();
            int slots = account == null ? 0 : HistorySync.backgroundDownloadLimit(account);
            switch (PrivateTrackJobPolicy.check(age, account, active, slots)) {
                case WAIT: return outcome(true,"waiting_for_native_session_or_settings");
                case STOP: return outcome(false,"expired_or_account_or_setting_changed");
                case RUN: break;
            }
            String key = request.getString("request");
            var storage = new PrivateTrackPlayback(this, account,
                    () -> HistorySync.backgroundDownloadLimit(account) > 0 ? HistorySync.activeCollectionAccount() : null);
            if (storage.hasSavedRequest(key)) return outcome(false,"already_published");
            if (!NativeConditions.allow(this) || !storage.hasFreeSpace()) {
                return outcome(true,"waiting_for_device_conditions");
            }
            if (storage.tracks().size() >= slots) return outcome(false,"collection_limit");
            storage.saveAuthorizedAudio(PrivateTrackJobPolicy.source(request.getString("source")),key);
            return outcome(false,"published");
        } catch (InterruptedException cancelled) {
            Thread.currentThread().interrupt();
            return outcome(true,"interrupted");
        } catch (java.net.SocketTimeoutException | java.net.UnknownHostException transientFailure) {
            return outcome(true,"network_retry");
        } catch (IOException | RuntimeException deniedOrInvalid) {
            return outcome(false,"source_or_storage_failed");
        }
    }

    private static boolean outcome(boolean retry, String state) {
        event(state);
        return retry;
    }

    private static void event(String state) {
        Log.i(LOG_TAG,state+" pid="+android.os.Process.myPid());
    }
}
