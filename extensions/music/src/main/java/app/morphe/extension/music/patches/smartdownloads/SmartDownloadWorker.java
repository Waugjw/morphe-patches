/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5782
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.music.patches.smartdownloads;



import android.annotation.SuppressLint;
import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.BatteryManager;
import android.os.StatFs;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;


/**
 * Downloads the queued songs one at a time, highest priority first, with a pause between downloads.
 * Runs on the background thread of {@link SmartDownloadsManager}.
 */
public final class SmartDownloadWorker {

    private static final long INITIAL_DISPATCH_DELAY_MS = 500;

    private static final long RETRY_GUARD_DELAY_MS = 30_000;
    private static final int MIN_BATTERY_PERCENT = 15;
    private static final long MIN_DEVICE_FREE_BYTES = 500L * 1024 * 1024;
    private static final Comparator<QueueItem> QUEUE_ORDER = Comparator
            .comparingInt((QueueItem item) -> item.priority).reversed()
            .thenComparing(Comparator.comparingDouble((QueueItem item) -> item.score).reversed())
            .thenComparingLong(item -> item.enqueuedAtMs);

    public static final class QueueItem {
        public final String videoId;
        public final long enqueuedAtMs;
        public int priority;
        public double score;


        QueueItem(String videoId, int priority, double score, long enqueuedAtMs) {
            this.videoId = videoId;
            this.priority = priority;
            this.score = score;
            this.enqueuedAtMs = enqueuedAtMs;
        }
    }

    private final List<QueueItem> queue = new ArrayList<>();
    private final SmartDownloadsManager manager;
    private final ScheduledExecutorService executor;
    /**
     * If the next download is scheduled. Only used on the thread of the executor.
     */
    private boolean scheduled;

    SmartDownloadWorker(SmartDownloadsManager manager, ScheduledExecutorService executor) {
        this.manager = manager;
        this.executor = executor;
    }

    void enqueue(String videoId, int priority, double score) {
        synchronized (queue) {
            QueueItem existing = findLocked(videoId);
            if (existing != null) {
                existing.priority = Math.max(existing.priority, priority);
                existing.score = Math.max(existing.score, score);
            } else {
                queue.add(new QueueItem(videoId, priority, score, System.currentTimeMillis()));
                Logger.printDebug(() -> "Queued " + videoId + " priority: " + priority);
            }
            queue.sort(QUEUE_ORDER);
        }
        executor.execute(() -> scheduleNext(INITIAL_DISPATCH_DELAY_MS));
    }

    void reprioritize(SmartDownloadStore store, int playThreshold) {
        synchronized (queue) {
            for (QueueItem item : queue) {
                SmartDownloadTrack track = store.getTrack(item.videoId);
                if (track == null) continue;
                item.score = track.recommendationScore;
                if (item.priority < SmartDownloadTrack.PRIORITY_CRITICAL) {
                    item.priority = SmartScoringEngine.computePriority(track, playThreshold);
                }
            }
            queue.sort(QUEUE_ORDER);
        }
    }

    void removeFromQueue(String videoId) {
        synchronized (queue) {
            queue.removeIf(item -> item.videoId.equals(videoId));
        }
    }

    void clearQueue() {
        synchronized (queue) {
            queue.clear();
        }
    }

    int getPendingCount() {
        synchronized (queue) {
            return queue.size();
        }
    }

    List<QueueItem> getPendingSnapshot() {
        synchronized (queue) {
            return new ArrayList<>(queue);
        }
    }

    @Nullable
    private QueueItem findLocked(String videoId) {
        for (QueueItem item : queue) {
            if (item.videoId.equals(videoId)) return item;
        }
        return null;
    }

    private void scheduleNext(long delayMs) {
        if (scheduled || getPendingCount() == 0) return;
        scheduled = true;
        executor.schedule(this::processNext, delayMs, TimeUnit.MILLISECONDS);
    }

    private void processNext() {
        scheduled = false;
        if (app.morphe.extension.music.patches.HistoryTransfer.busy()) return;
        if (!Settings.SMART_DOWNLOADS.get()) return;

        if ((Settings.SMART_DOWNLOADS_WIFI_ONLY.get() && !isOnUnmeteredWifi())
                || (Settings.SMART_DOWNLOADS_BATTERY_GUARD.get() && isBatteryLow())
                || getAvailableDeviceBytes() < MIN_DEVICE_FREE_BYTES) {
            scheduleNext(RETRY_GUARD_DELAY_MS);
            return;
        }

        QueueItem item;
        synchronized (queue) {
            if (queue.isEmpty()) return;
            item = queue.remove(0);
        }

        SmartDownloadsPatch.saveTrack(item.videoId,manager);
        // Single-track trial. No second dispatch on a timer or on an ambiguous result.
    }

    @SuppressLint("MissingPermission")
    private static boolean isOnUnmeteredWifi() {
        Context context = Utils.getContext();
        ConnectivityManager manager = context.getSystemService(ConnectivityManager.class);
        Network network = manager.getActiveNetwork();
        if (network == null) return false;
        NetworkCapabilities capabilities = manager.getNetworkCapabilities(network);
        return capabilities != null
                && capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                && capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED);
    }

    private static boolean isBatteryLow() {
        BatteryManager battery = Utils.getContext().getSystemService(BatteryManager.class);
        // The capacity is not a positive number if the device does not report it.
        final int percent = battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
        return !battery.isCharging() && percent > 0 && percent < MIN_BATTERY_PERCENT;
    }

    static long getAvailableDeviceBytes() {
        return new StatFs(Utils.getContext().getFilesDir().getAbsolutePath()).getAvailableBytes();
    }
}
