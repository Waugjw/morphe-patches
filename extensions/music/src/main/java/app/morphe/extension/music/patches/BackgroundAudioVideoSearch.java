/*
 * Copyright 2026 Morphe.
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import android.Manifest;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.os.SystemClock;

import androidx.annotation.Nullable;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.Setting;

/** One discovery job and one small, occurrence-bound result in memory. */
public final class BackgroundAudioVideoSearch {
    private static final long STABLE_MS = 6_000;
    static final long DISCOVERY_TTL_MS = 5 * 60_000;
    private static final Object lock = new Object();
    @Nullable private static Work active;
    @Nullable private static Source attempted;
    @Nullable private static Warm warm;
    private static boolean listening;
    private static long startGeneration;
    private static final SharedPreferences.OnSharedPreferenceChangeListener listener = (prefs, key) -> {
        if (Settings.BACKGROUND_AUDIO_VIDEO_SEARCH.key.equals(key)
                || Settings.BACKGROUND_AUDIO_VIDEO_WIFI_ONLY.key.equals(key)
                || Settings.ENABLE_AUDIO_VIDEO_SWITCH.key.equals(key)) {
            refresh();
            EnableAudioVideoSwitchPatch.refreshPills();
            AudioVideoChoiceDialog.scheduleRecheck();
        }
    };

    private BackgroundAudioVideoSearch() {}

    /** Rewritten only by the optional patch. */
    public static boolean isPatchIncluded() {
        return false;
    }

    static boolean enabled() {
        return isPatchIncluded() && Settings.BACKGROUND_AUDIO_VIDEO_SEARCH.get()
                && Settings.ENABLE_AUDIO_VIDEO_SWITCH.get();
    }

    record Source(String id, String type, long duration, long ticket, Object queue, Object lane, Object item,
                  EnableAudioVideoSwitchPatch.Condition current) {
        boolean same(@Nullable Source other) {
            return other != null && ticket == other.ticket && queue == other.queue && lane == other.lane
                    && item == other.item && id.equals(other.id) && type.equals(other.type);
        }
    }

    static final class Work {
        final Source source;
        final CountDownLatch done = new CountDownLatch(1);
        volatile boolean cancelled;
        boolean running;
        long startToken;
        long nextNetworkCheck;
        boolean networkAllowed;

        Work(Source source) {
            this.source = source;
        }

        boolean current() {
            if (!canContinue(enabled(), false)) return false;
            long now = SystemClock.elapsedRealtime();
            if (now >= nextNetworkCheck) {
                networkAllowed = networkPermitsDiscovery();
                nextNetworkCheck = now + 1_000;
            }
            return networkAllowed && !(Settings.CROSSFADE_ENABLED.isAvailable() && CrossfadePatch.smartSwitchCast());
        }

        boolean canContinue(boolean featureEnabled, boolean userPending) {
            return !cancelled && featureEnabled && !userPending
                    && SmartVideoCache.current(source.ticket()) && source.current().ok();
        }
    }

    record Warm(Source source, AudioVideoSearch.Discovery discovery, long expires) {
        boolean valid(long now, long ticket, Object queue, Object item, String id) {
            return now < expires && source.ticket() == ticket && source.queue() == queue
                    && source.item() == item && source.id().equals(id);
        }
    }

    static boolean allowNetwork(boolean wifiOnly, boolean connected, boolean wifi) {
        return connected && (!wifiOnly || wifi);
    }

    private static boolean networkPermitsDiscovery() {
        Context context = Utils.getContext();
        if (context == null || context.checkSelfPermission(Manifest.permission.ACCESS_NETWORK_STATE)
                != PackageManager.PERMISSION_GRANTED) return false;
        ConnectivityManager manager = context.getSystemService(ConnectivityManager.class);
        if (manager == null) return false;
        NetworkCapabilities capabilities = manager.getNetworkCapabilities(manager.getActiveNetwork());
        return capabilities != null && allowNetwork(Settings.BACKGROUND_AUDIO_VIDEO_WIFI_ONLY.get(),
                capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET),
                capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI));
    }

    static void refresh() {
        if (!isPatchIncluded()) return;
        Source source = enabled() ? EnableAudioVideoSwitchPatch.backgroundSource() : null;
        Work scheduled = null;
        boolean clearBadge = false;
        synchronized (lock) {
            if (!listening && Utils.getContext() != null) {
                Setting.preferences.preferences.registerOnSharedPreferenceChangeListener(listener);
                listening = true;
            }
            if (warm != null && !warm.source().same(source)) {
                warm = null;
                clearBadge = true;
            }
            if (source == null) attempted = null;
            if (active != null && !active.source.same(source)) {
                active.cancelled = true;
                if (!active.running) active = null;
            }
            if (active == null && canSchedule(source, attempted, EnableAudioVideoSwitchPatch.manualSwitchInProgress())) {
                attempted = source;
                active = scheduled = new Work(source);
                scheduled.startToken = ++startGeneration;
            }
        }
        if (clearBadge) EnableAudioVideoSwitchPatch.refreshPills();
        if (scheduled != null) {
            long token = scheduled.startToken;
            Utils.runOnMainThreadDelayed(() -> start(token), STABLE_MS);
        }
    }

    static boolean canSchedule(@Nullable Source source, @Nullable Source previous, boolean userPending) {
        return source != null && !source.same(previous) && !userPending;
    }

    static void clear() {
        synchronized (lock) {
            if (active != null) {
                active.cancelled = true;
                if (!active.running) active = null;
            }
            warm = null;
            attempted = null;
        }
        EnableAudioVideoSwitchPatch.refreshPills();
        AudioVideoChoiceDialog.scheduleRecheck();
    }

    private static void start(long token) {
        Work work;
        synchronized (lock) {
            work = active;
            if (work == null || work.startToken != token) return;
            if (!work.canContinue(enabled(), EnableAudioVideoSwitchPatch.manualSwitchInProgress())) {
                active = null;
                return;
            }
            work.running = true;
        }
        try {
            Utils.runOnBackgroundThread(() -> search(work));
        } catch (RuntimeException ex) {
            finish(work);
            EnableAudioVideoSwitchPatch.debug(0, () -> "DISCOVERY_SCHEDULE_FAILED " + ex.getClass().getSimpleName());
        }
    }

    @Nullable
    static Warm warmed(String id, long ticket, Object queue, Object item) {
        if (!enabled()) return null;
        synchronized (lock) {
            Warm result = warm;
            return result != null && result.valid(SystemClock.elapsedRealtime(), ticket, queue, item, id) ? result : null;
        }
    }

    static boolean hasMusicVideo(String id) {
        if (!enabled()) return false;
        Warm candidate;
        synchronized (lock) {
            candidate = warm;
        }
        return candidate != null && id.equals(candidate.source().id())
                && SystemClock.elapsedRealtime() < candidate.expires()
                && SmartVideoCache.current(candidate.source().ticket())
                && candidate.source().current().ok() && candidate.discovery().hasMusicVideo();
    }

    @Nullable
    static AudioVideoSearch.Discovery joinAudio(Source source) throws InterruptedException {
        Work match;
        synchronized (lock) {
            match = active;
            if (match == null || !match.running || match.cancelled || !match.source.same(source)) match = null;
        }
        if (match != null) {
            EnableAudioVideoSwitchPatch.debug(0, () -> "DISCOVERY_JOIN");
            if (!match.done.await(AudioVideoSearchClient.SEARCH_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
                throw new InterruptedException("Discovery deadline");
            }
        }
        Warm result = warmed(source.id(), source.ticket(), source.queue(), source.item());
        return result == null ? null : result.discovery();
    }

    private static void search(Work work) {
        try {
            if (!work.current()) {
                EnableAudioVideoSwitchPatch.debug(0, () -> "DISCOVERY_INELIGIBLE");
                return;
            }
            Source source = work.source;
            var client = new AudioVideoSearchClient(work::current, 0);
            var search = new AudioVideoSearch(client, work::current, 0);
            var local = EnableAudioVideoSwitchPatch.backgroundMetadata(source, work::current);
            var discovery = search.discoverAlternatives(source.id(), source.type(), source.duration(), local);
            if (discovery == null || discovery.suggestions().isEmpty() || !work.current()) {
                EnableAudioVideoSwitchPatch.debug(0, () -> "DISCOVERY_EMPTY_OR_CANCELLED");
                return;
            }
            Warm entry = new Warm(source, discovery, SystemClock.elapsedRealtime() + DISCOVERY_TTL_MS);
            synchronized (lock) {
                if (active != work || work.cancelled || !enabled() || !SmartVideoCache.current(source.ticket())) return;
                warm = entry;
            }
            EnableAudioVideoSwitchPatch.debug(0, () -> "DISCOVERY_READY count=" + discovery.suggestions().size());
            EnableAudioVideoSwitchPatch.refreshPills();
            long expires = entry.expires();
            Utils.runOnMainThreadDelayed(() -> expire(expires), DISCOVERY_TTL_MS);
        } catch (RuntimeException ex) {
            EnableAudioVideoSwitchPatch.debug(0, () -> "DISCOVERY_FAILED " + ex.getClass().getSimpleName());
        } finally {
            finish(work);
        }
    }

    private static void expire(long deadline) {
        synchronized (lock) {
            if (warm == null || warm.expires() != deadline) return;
            warm = null;
        }
        EnableAudioVideoSwitchPatch.refreshPills();
        AudioVideoChoiceDialog.scheduleRecheck();
    }

    private static void finish(Work work) {
        synchronized (lock) {
            if (active == work) active = null;
        }
        work.done.countDown();
        refresh();
    }
}
