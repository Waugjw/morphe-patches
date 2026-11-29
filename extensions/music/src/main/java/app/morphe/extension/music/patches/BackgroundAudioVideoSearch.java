/*
 * Copyright 2026 Morphe.
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.Nullable;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.Setting;

/** One speculative search for the current, fully identified local track. */
public final class BackgroundAudioVideoSearch {
    private static final Object lock = new Object();
    @Nullable private static Work active;
    @Nullable private static Source attempted;
    @Nullable private static Warm warm;
    private static boolean listening;
    private static final SharedPreferences.OnSharedPreferenceChangeListener listener = (prefs, key) -> {
        if (Settings.BACKGROUND_AUDIO_VIDEO_SEARCH.key.equals(key)
                || Settings.ENABLE_AUDIO_VIDEO_SWITCH.key.equals(key)) {
            refresh();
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
        volatile boolean cancelled;

        Work(Source source) {
            this.source = source;
        }

        boolean current() {
            return canContinue(enabled(), EnableAudioVideoSwitchPatch.manualSwitchInProgress());
        }

        boolean canContinue(boolean featureEnabled, boolean userPending) {
            return !cancelled && featureEnabled && !userPending
                    && SmartVideoCache.current(source.ticket()) && source.current().ok();
        }
    }

    record Warm(Source source, @Nullable SmartVideoCache.Mapping mapping,
                @Nullable AudioVideoSearch.Recording version) {}

    static void refresh() {
        if (!isPatchIncluded()) return;
        Work work;
        Source source = enabled() ? EnableAudioVideoSwitchPatch.backgroundSource() : null;
        synchronized (lock) {
            if (!listening && Utils.getContext() != null) {
                Setting.preferences.preferences.registerOnSharedPreferenceChangeListener(listener);
                listening = true;
            }
            if (!enabled()) {
                if (active != null) active.cancelled = true;
                attempted = null;
                warm = null;
                return;
            }
            if (warm != null && !warm.source().same(source)) warm = null;
            if (source == null) attempted = null;
            if (active != null) {
                if (!active.source.same(source)) active.cancelled = true;
                return;
            }
            if (!canSchedule(source, attempted, EnableAudioVideoSwitchPatch.manualSwitchInProgress())) return;
            attempted = source;
            active = work = new Work(source);
        }
        try {
            Utils.runOnBackgroundThread(() -> search(work));
        } catch (RuntimeException ex) {
            synchronized (lock) {
                if (active == work) active = null;
            }
            Logger.printDebug(() -> "Could not schedule background audio/video search");
        }
    }

    static boolean canSchedule(@Nullable Source source, @Nullable Source previous, boolean userPending) {
        return source != null && !source.same(previous) && !userPending;
    }

    static void cancelForUser() {
        if (!isPatchIncluded()) return;
        Source source = enabled() ? EnableAudioVideoSwitchPatch.backgroundSource() : null;
        synchronized (lock) {
            if (active != null) active.cancelled = true;
            if (source != null) attempted = source;
        }
    }

    @Nullable
    static Warm warmed(String id, long ticket, Object queue, Object item) {
        if (!enabled()) return null;
        synchronized (lock) {
            if (warm == null) return null;
            Source source = warm.source();
            return source.id().equals(id) && source.ticket() == ticket && source.queue() == queue
                    && source.item() == item ? warm : null;
        }
    }

    private static void search(Work work) {
        Source source = work.source;
        try {
            if (!work.current() || EnableAudioVideoSwitchPatch.hasRememberedPair(source.id())) return;
            Context context = Utils.getContext();
            if (context == null) return;
            boolean audioSource = EnableAudioVideoSwitchPatch.AUDIO_TYPE.equals(source.type());
            var direction = AudioVideoSearch.Direction.VIDEO;
            if (!work.current()) return;
            if (audioSource && !SmartVideoCache.lookup(context, source.ticket(), source.id(), direction, 0).isEmpty()) {
                return;
            }
            var client = new AudioVideoSearchClient(work::current, 0);
            var search = new AudioVideoSearch(client, work::current, 0);
            var local = EnableAudioVideoSwitchPatch.backgroundMetadata(source, work::current);
            var result = audioSource
                    ? search.discover(source.id(), source.type(), source.duration(), direction, null, local, null)
                    : search.discoverVersion(source.id(), source.type(), source.duration(),
                            AudioVideoSearch.VersionGoal.MUSIC_VIDEO, local, null, null);
            var version = search.verifiedVersion();
            if ((result.evidence() != null || version != null) && work.current()) {
                synchronized (lock) {
                    if (active == work && !work.cancelled && enabled()) {
                        warm = new Warm(source, result.evidence(), version);
                    }
                }
            }
        } catch (RuntimeException ex) {
            Logger.printDebug(() -> "Background audio/video search cancelled: " + ex.getClass().getSimpleName());
        } finally {
            synchronized (lock) {
                if (active == work) active = null;
            }
            refresh();
        }
    }
}
