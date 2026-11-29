/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3471
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import android.content.Context;
import android.media.AudioManager;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.View;

import androidx.annotation.Nullable;

import org.json.JSONObject;

import java.lang.ref.WeakReference;
import java.util.Collections;
import java.util.Locale;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.WeakHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import app.morphe.extension.music.patches.jam.JamMirror;
import app.morphe.extension.music.patches.jam.QueueCommand;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.music.shared.VideoInformation;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.StringRef;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.OfflineVideoExporter;

@SuppressWarnings("unused")
public final class EnableAudioVideoSwitchPatch {

    public interface NativeClickAccess {
        boolean patch_atvCanSwitchNatively();
        void patch_atvRunNativeSwitch();
    }

    public interface NativeModeAccess {
        void patch_atvPublishMode(boolean video);
    }

    public interface NativeSilentModeAccess {
        void patch_atvSetModeSilently(boolean video);
    }

    @Nullable private static volatile String confirmedFallbackId;

    public interface QueueAccess {
        void patch_atvEnqueue(byte[] command);
        Executor patch_atvExecutor();
        int patch_atvCurrentIndex();
        Object[] patch_atvItems();
        String patch_atvVideoId(Object item);
        void patch_atvRemove(Object item);
        void patch_atvMove(int from, int to);
        Object patch_atvPrimaryLane();
        void patch_atvAddListener(Object lane, Object listener);
        @SuppressWarnings("BooleanMethodIsAlwaysInverted")
        boolean patch_atvLocal();
    }

    public interface TrackMetadata {
        String patch_atvTitle();
        String patch_atvArtist();
    }

    public interface PillAppearance {
        void patch_atvRefreshIcons();
    }

    interface Condition {
        boolean ok();
    }

    static final String INNERTUBE_URL = "https://music.youtube.com/youtubei/v1/";
    // Public client key already used by the Morphe Music requests.
    static final String INNERTUBE_KEY_QUERY = "?key=AIzaSyAOghZGza2MQSZkY_zfZ370N-PUdXEo8AI";
    static final String SEARCH_URL = INNERTUBE_URL + "search" + INNERTUBE_KEY_QUERY;

    static final String AUDIO_TYPE = "MUSIC_VIDEO_TYPE_ATV";
    static final String VIDEO_TYPE = "MUSIC_VIDEO_TYPE_OMV";
    static final String OFFICIAL_MUSIC_TYPE = "MUSIC_VIDEO_TYPE_OFFICIAL_SOURCE_MUSIC";
    static final String USER_MUSIC_TYPE = "MUSIC_VIDEO_TYPE_UGC";

    // Main-thread render state. The weak keys are the native pill views.
    private static final Map<View, Float> pillAlphas = new WeakHashMap<>();
    private static final AtomicBoolean pillRefreshPosted = new AtomicBoolean();
    private static volatile boolean hasRenderedPill;

    private record Track(String id, String type) {
    }

    private record SwitchRequest(long operation, long cacheTicket, Track source, long durationMs, boolean toVideo, WeakReference<Object> dispatcher) {
    }

    record QueueOccurrence(QueueAccess queue, Object lane, Object item, int index) {
        @Nullable static QueueOccurrence capture(QueueAccess access) {
            int index = access.patch_atvCurrentIndex();
            Object item = itemAt(access, index);
            return item == null ? null : new QueueOccurrence(access, access.patch_atvPrimaryLane(), item, index);
        }

        boolean matches(@Nullable QueueAccess access) {
            return access == queue && access.patch_atvLocal() && !JamMirror.active()
                    && access.patch_atvPrimaryLane() == lane && access.patch_atvCurrentIndex() == index
                    && itemAt(access, index) == item;
        }
    }

    record VersionPair(String headphones, String picture, @Nullable Long offsetToPicture, QueueOccurrence at) {
        boolean has(String id) {
            return headphones.equals(id) || picture.equals(id);
        }

        String target(boolean toVideo) {
            return toVideo ? picture : headphones;
        }

        @Nullable Long offset(boolean toVideo) {
            return offsetToPicture == null || toVideo ? offsetToPicture
                    : offsetToPicture == Long.MIN_VALUE ? null : -offsetToPicture;
        }
    }

    private record VersionSelection(QueueOccurrence source, Object[] order,
                                    @Nullable AudioVideoSearch.VersionGoal goal, @Nullable VersionPair pair) {
        boolean current(@Nullable QueueAccess access) {
            return source.matches(access) && sameQueueOrder(order, source.queue().patch_atvItems());
        }
    }

    @Nullable private static volatile VersionPair versionPair;
    private static final AtomicReference<SwitchRequest> choosingVersion = new AtomicReference<>();
    private static final AtomicReference<SwitchRequest> movingVersion = new AtomicReference<>();

    @Nullable private static volatile Track currentTrack;
    private static final AtomicLong operationIds = new AtomicLong();
    private static final AtomicReference<SwitchRequest> pendingSwitch = new AtomicReference<>();

    // Only the pill's main-thread click handler reads and writes these fields.
    private static final long NATIVE_CLICK_INTERVAL_MS = 500;
    @Nullable private static Track lastNativeClickTrack;
    private static long lastNativeClickTime;
    private record NativeChoice(String source, long expires) {}
    @Nullable private static volatile NativeChoice nativeChoice;

    private static volatile WeakReference<QueueAccess> queue = new WeakReference<>(null);

    static final int SONG_VERSIONS_TO_REMEMBER = 300;

    /** Both versions of each track switched, so the toggle returns to the very same entry. */
    private static final Map<String, String> switchedVersions = Collections.synchronizedMap(
            Utils.createSizeRestrictedMap(SONG_VERSIONS_TO_REMEMBER));

    /** Only matters if a queue change doesn't get reported. */
    private static final long MAX_WAIT_FOR_QUEUE_CHANGE_MILLISECONDS = 100;

    private static final Object queueChanged = new Object();
    private static long playbackRevision;
    private static final AtomicReference<SwitchRequest> waitingForFade = new AtomicReference<>();

    static {
        VideoInformation.addVideoIdListener(id -> {
            VersionPair pair = versionPair;
            if (pair != null && !pair.has(id)) versionPair = null;
            if (!id.equals(confirmedFallbackId)) confirmedFallbackId = null;
            signalPlaybackChange();
            BackgroundAudioVideoSearch.refresh();
            AudioVideoChoiceDialog.scheduleRecheck();
            NativeChoice choice = nativeChoice;
            if (choice != null && choice.expires() == Long.MAX_VALUE && !choice.source().equals(id)) nativeChoice = null;
            Track track = currentTrack;
            if (track != null && id.equals(track.id()) && Settings.CROSSFADE_ENABLED.isAvailable()) {
                CrossfadePatch.onSmartTrack(id, AUDIO_TYPE.equals(track.type()));
            }
        });
    }

    private EnableAudioVideoSwitchPatch() {
    }

    public static void capture(QueueAccess access) {
        queue = new WeakReference<>(access);
        recheckVersionPair();
        AudioVideoChoiceDialog.scheduleRecheck();
        signalPlaybackChange();
        BackgroundAudioVideoSearch.refresh();
        Logger.printDebug(() -> "audio/video switch: captured queue " + access.hashCode());
    }

    /** Receives musicVideoType from the same player-response model as VideoInformation. */
    public static void setCurrentTrack(String id, @Nullable String type) {
        Track next = Settings.ENABLE_AUDIO_VIDEO_SWITCH.get() && VideoInformation.isVideoId(id)
                && (AUDIO_TYPE.equals(type) || VIDEO_TYPE.equals(type) || OFFICIAL_MUSIC_TYPE.equals(type)
                    || USER_MUSIC_TYPE.equals(type)) ? new Track(id, type) : null;
        if (!Objects.equals(currentTrack, next)) {
            currentTrack = next;
            if (next != null && id.equals(VideoInformation.getVideoId())) {
                if (Settings.CROSSFADE_ENABLED.isAvailable()) {
                    CrossfadePatch.onSmartTrack(id, AUDIO_TYPE.equals(next.type()));
                }
                NativeChoice choice = nativeChoice;
                if (choice != null && !AUDIO_TYPE.equals(next.type()) && !choice.source().equals(id)
                        && SystemClock.uptimeMillis() < choice.expires()) {
                    nativeChoice = new NativeChoice(id, Long.MAX_VALUE);
                }
            }
            refreshPills();
            AudioVideoChoiceDialog.scheduleRecheck();
            signalPlaybackChange();
            BackgroundAudioVideoSearch.refresh();
        }
    }

    public static void resetCurrentTrack() {
        currentTrack = null;
        AudioVideoChoiceDialog.scheduleRecheck();
        signalPlaybackChange();
        BackgroundAudioVideoSearch.refresh();
        nativeChoice = null;
        refreshPills();
    }

    public static boolean canHandlePillClick() {
        Track track = currentTrack;
        return track != null && isCurrentTrack(track);
    }

    public static void applyPillAlpha(View pill, float stockAlpha) {
        if (pill instanceof PillAppearance) {
            pillAlphas.put(pill, stockAlpha);
            hasRenderedPill = true;
        }
        pill.setAlpha(canHandlePillClick() ? 1.0f : stockAlpha);
    }

    public static boolean renderPillAvailable(View pill, boolean stockAvailable) {
        if (pill instanceof PillAppearance && !pillAlphas.containsKey(pill)) {
            // The icon-tint experiment bypasses the controller's whole-view alpha setter.
            pillAlphas.put(pill, null);
            hasRenderedPill = true;
        }
        return stockAvailable || canHandlePillClick();
    }

    private static void refreshPills() {
        if (!hasRenderedPill || !pillRefreshPosted.compareAndSet(false, true)) return;
        Utils.runOnMainThread(() -> {
            pillRefreshPosted.set(false);
            boolean eligible = canHandlePillClick();
            for (Map.Entry<View, Float> entry : pillAlphas.entrySet()) {
                View pill = entry.getKey();
                if (!(pill instanceof PillAppearance appearance) || !pill.isAttachedToWindow()) continue;
                Float stockAlpha = entry.getValue();
                if (stockAlpha != null) pill.setAlpha(eligible ? 1.0f : stockAlpha);
                appearance.patch_atvRefreshIcons();
            }
        });
    }

    /**
     * Entry from the stock pill listener for touch, keyboard and accessibility.
     * On the stock path the app handles availability and its selected state.
     */
    public static boolean handlePillClick(
            Object dispatcher, boolean nativeAccess, boolean nativeAvailable, boolean audioSelected
    ) {
        Track track = currentTrack;
        if (track == null || !isCurrentTrack(track)) return false;
        SwitchRequest choosing = choosingVersion.getAndSet(null);
        if (choosing != null && pendingSwitch.compareAndSet(choosing, null)) {
            signalPlaybackChange();
            AudioVideoChoiceDialog.scheduleRecheck();
        }
        SwitchRequest waiting = waitingForFade.getAndSet(null);
        if (waiting != null && pendingSwitch.compareAndSet(waiting, null)) {
            lastNativeClickTrack = null;
            signalPlaybackChange();
        }
        if (pendingSwitch.get() != null) return true;
        BackgroundAudioVideoSearch.cancelForUser();
        boolean stalePill = track.id().equals(confirmedFallbackId)
                && AUDIO_TYPE.equals(track.type()) != audioSelected;
        boolean revealPicture = nativeAccess && !AUDIO_TYPE.equals(track.type()) && audioSelected && !stalePill;
        VersionPair pair = versionPair;
        if (nativeAccess && dispatcher instanceof NativeSilentModeAccess && pair != null && pair.has(track.id()) && pair.at().matches(capturedQueue())) {
            boolean toVideo = pair.headphones().equals(track.id());
            return requestVersion(track, dispatcher, pair, toVideo);
        }
        if (revealPicture && (nativeAvailable || dispatcher instanceof NativeModeAccess)) {
            if (BackgroundAudioVideoSearch.enabled() && dispatcher instanceof NativeSilentModeAccess
                    && requestVersion(track, dispatcher, null, true)) return true;
            return runOrDeferNative(track, dispatcher, true, true);
        }
        if (nativeAccess && nativeAvailable && !stalePill) {
            long now = SystemClock.uptimeMillis();
            if (lastNativeClickTrack == track && now - lastNativeClickTime < NATIVE_CLICK_INTERVAL_MS) {
                return true;
            }
            boolean handled = runOrDeferNative(track, dispatcher, audioSelected, false);
            lastNativeClickTrack = track;
            lastNativeClickTime = now;
            return handled;
        }

        boolean toVideo = AUDIO_TYPE.equals(track.type());
        // An OMV can already be the current recording with its picture hidden. Switching
        // to Video in that mode requires the stock mode transition, not an ATV lookup.
        if (toVideo != audioSelected && !stalePill) {
            Utils.showToastShort(StringRef.str("morphe_music_audio_video_switch_unavailable"));
            return true;
        }

        SwitchRequest request = new SwitchRequest(operationIds.incrementAndGet(), SmartVideoCache.ticket(),
                track, VideoInformation.getVideoLength(), toVideo, new WeakReference<>(dispatcher));
        if (!pendingSwitch.compareAndSet(null, request)) return true;
        try {
            Utils.runOnBackgroundThread(() -> performSwitch(request));
        } catch (RuntimeException ex) {
            pendingSwitch.compareAndSet(request, null);
            Logger.printException(() -> "Could not schedule audio/video switch", ex);
        }
        return true;
    }

    private static boolean requestVersion(Track track, Object dispatcher, @Nullable VersionPair pair, boolean toVideo) {
        QueueAccess access = capturedQueue();
        if (access == null || !access.patch_atvLocal() || JamMirror.active()) return false;
        QueueOccurrence occurrence = QueueOccurrence.capture(access);
        if (occurrence == null || !track.id().equals(access.patch_atvVideoId(occurrence.item()))) return false;
        SwitchRequest request = new SwitchRequest(operationIds.incrementAndGet(), SmartVideoCache.ticket(), track,
                VideoInformation.getVideoLength(), toVideo, new WeakReference<>(dispatcher));
        if (!pendingSwitch.compareAndSet(null, request)) return true;
        Object[] order = queueOrder(access);
        if (order == null || !occurrence.matches(access)) {
            pendingSwitch.compareAndSet(request, null);
            return false;
        }
        VersionSelection selection = new VersionSelection(occurrence, order, null, pair);
        Condition current = () -> pendingSwitch.get() == request && isCurrentTrack(track)
                && selection.current(capturedQueue());
        Runnable cancel = () -> {
            choosingVersion.compareAndSet(request, null);
            pendingSwitch.compareAndSet(request, null);
        };
        choosingVersion.set(request);
        if (pair != null) {
            startVersionSearch(request, selection, cancel);
        } else {
            AudioVideoChoiceDialog.showVersions(() -> current.ok() && BackgroundAudioVideoSearch.enabled(),
                    () -> {
                        cancel.run();
                        Object handler = request.dispatcher().get();
                        if (handler != null && isCurrentTrack(track)
                                && selection.current(capturedQueue())
                                && (!(handler instanceof NativeClickAccess click)
                                        || click.patch_atvCanSwitchNatively())) {
                            runOrDeferNative(track, handler, true, true);
                        }
                    },
                    goal -> startVersionSearch(request, new VersionSelection(occurrence, order, goal, null), cancel),
                    cancel);
        }
        return true;
    }

    private static void startVersionSearch(SwitchRequest request, VersionSelection selection, Runnable cancel) {
        try {
            Utils.runOnBackgroundThread(() -> performSwitch(request, null, selection.source().item(), selection));
        } catch (RuntimeException ex) {
            cancel.run();
        }
    }

    private static void recheckVersionPair() {
        VersionPair pair = versionPair;
        if (pair != null && movingVersion.get() == null && !pair.at().matches(capturedQueue())) versionPair = null;
    }

    private static boolean runOrDeferNative(Track track, Object dispatcher, boolean video,
                                            boolean pictureOnly) {
        boolean crossfade = dispatcher instanceof CrossfadePatch.VideoToggleAccess;
        long operation = operationIds.incrementAndGet();
        if (crossfade && video && CrossfadePatch.isTransferInProgress()) {
            QueueAccess access = capturedQueue();
            if (access == null) return true;
            Object item = itemAt(access, access.patch_atvCurrentIndex());
            Object lane = access.patch_atvPrimaryLane();
            Object[] order = queueOrder(access);
            if (item == null || !track.id().equals(access.patch_atvVideoId(item))) return true;
            SwitchRequest request = new SwitchRequest(operation, SmartVideoCache.ticket(), track,
                    VideoInformation.getVideoLength(), video, new WeakReference<>(dispatcher));
            if (!pendingSwitch.compareAndSet(null, request)) return true;
            Condition current = () -> pendingSwitch.get() == request && isCurrentTrack(track)
                    && capturedQueue() == access && access.patch_atvLocal() && !JamMirror.active()
                    && access.patch_atvPrimaryLane() == lane && itemAt(access, access.patch_atvCurrentIndex()) == item
                    && sameQueueOrder(order, access.patch_atvItems());
            scheduleNativeAfterFade(request, current, pictureOnly);
            return true;
        }
        if (crossfade && video && !CrossfadePatch.canStartSmartSwitch()) {
            showSwitchMessage(track, "morphe_music_audio_video_switch_unavailable");
            return true;
        }
        return runNative(track, dispatcher, video, pictureOnly, false);
    }

    private static void scheduleNativeAfterFade(SwitchRequest request, Condition current, boolean pictureOnly) {
        waitingForFade.set(request);
        try {
            Utils.runOnBackgroundThread(() -> {
                try {
                    if (!awaitTransferEnd(current, CrossfadePatch::isTransferInProgress)) {
                        waitingForFade.compareAndSet(request, null);
                        pendingSwitch.compareAndSet(request, null);
                        return;
                    }
                    Utils.runOnMainThread(() -> {
                        if (current.ok() && CrossfadePatch.isTransferInProgress()) {
                            scheduleNativeAfterFade(request, current, pictureOnly);
                            return;
                        }
                        waitingForFade.compareAndSet(request, null);
                        boolean ready = current.ok() && CrossfadePatch.canStartSmartSwitch();
                        if (!pendingSwitch.compareAndSet(request, null) || !ready) return;
                        Object handler = request.dispatcher().get();
                        if (handler != null) runNative(request.source(), handler, request.toVideo(), pictureOnly, true);
                    });
                } catch (RuntimeException ex) {
                    waitingForFade.compareAndSet(request, null);
                    pendingSwitch.compareAndSet(request, null);
                }
            });
        } catch (RuntimeException ex) {
            waitingForFade.compareAndSet(request, null);
            pendingSwitch.compareAndSet(request, null);
        }
    }

    private static boolean runNative(Track track, Object dispatcher, boolean video, boolean pictureOnly, boolean replay) {
        if (replay && (!(dispatcher instanceof NativeClickAccess click) || !click.patch_atvCanSwitchNatively())) return true;
        if (dispatcher instanceof CrossfadePatch.VideoToggleAccess toggle) {
            CrossfadePatch.observeNativeSmartSwitch(toggle, track.id(), video);
        }
        if (pictureOnly) {
            nativeChoice = new NativeChoice(track.id(), Long.MAX_VALUE);
            if (dispatcher instanceof NativeModeAccess) {
                publishNativeMode(dispatcher, true);
                return true;
            }
        } else {
            nativeChoice = video ? new NativeChoice(track.id(), SystemClock.uptimeMillis() + 4_000) : null;
        }
        if (replay && dispatcher instanceof NativeClickAccess click) click.patch_atvRunNativeSwitch();
        return replay;
    }

    private static boolean waitForFade(SwitchRequest request, Condition current) {
        waitingForFade.set(request);
        try {
            return awaitTransferEnd(current, CrossfadePatch::isTransferInProgress);
        } finally {
            waitingForFade.compareAndSet(request, null);
        }
    }

    static boolean awaitTransferEnd(Condition current, Condition fading) {
        try {
            while (true) {
                long revision;
                synchronized (queueChanged) {
                    revision = playbackRevision;
                }
                if (!current.ok()) return false;
                if (!fading.ok()) return current.ok();
                synchronized (queueChanged) {
                    if (playbackRevision == revision) queueChanged.wait();
                }
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    static void signalPlaybackChange() {
        synchronized (queueChanged) {
            playbackRevision++;
            queueChanged.notifyAll();
        }
    }

    static boolean manualSwitchInProgress() {
        NativeChoice nativeSwitch = nativeChoice;
        return pendingSwitch.get() != null || nativeSwitch != null
                && nativeSwitch.expires() != Long.MAX_VALUE && SystemClock.uptimeMillis() < nativeSwitch.expires();
    }

    static boolean protectsManualSource(String id) {
        SwitchRequest request = pendingSwitch.get();
        return request != null && request.source().id().equals(id);
    }

    static boolean protectsNativeChoice(String id) {
        NativeChoice choice = nativeChoice;
        if (choice == null || SystemClock.uptimeMillis() >= choice.expires()) return false;
        Track track = currentTrack;
        return choice.source().equals(id) || track != null && id.equals(track.id()) && !AUDIO_TYPE.equals(track.type());
    }

    private static boolean isCurrentTrack(Track track) {
        return Settings.ENABLE_AUDIO_VIDEO_SWITCH.get() && currentTrack == track
                && track.id().equals(VideoInformation.getVideoId());
    }

    @Nullable
    static BackgroundAudioVideoSearch.Source backgroundSource() {
        Track track = currentTrack;
        QueueAccess access = capturedQueue();
        if (track == null || access == null || !isCurrentTrack(track)
                || !access.patch_atvLocal() || JamMirror.active() || OfflineVideoExporter.isExportable(track.id())) return null;
        Object item = itemAt(access, access.patch_atvCurrentIndex());
        if (item == null || !track.id().equals(access.patch_atvVideoId(item))) return null;
        Object lane = access.patch_atvPrimaryLane();
        return new BackgroundAudioVideoSearch.Source(track.id(), track.type(), VideoInformation.getVideoLength(),
                SmartVideoCache.ticket(), access, lane, item, () -> isCurrentTrack(track)
                    && capturedQueue() == access && access.patch_atvLocal() && !JamMirror.active()
                    && access.patch_atvPrimaryLane() == lane && itemAt(access, access.patch_atvCurrentIndex()) == item);
    }

    static boolean hasRememberedPair(String id) {
        return switchedVersions.containsKey(id);
    }

    @Nullable
    static AudioVideoSearch.Recording backgroundMetadata(BackgroundAudioVideoSearch.Source source, Condition current) {
        return readSourceMetadata((QueueAccess) source.queue(), source.item(), source.id(), source.type(),
                source.duration(), 0, current);
    }

    private static void performSwitch(SwitchRequest request) {
        performSwitch(request, null, null, null);
    }

    private static void performSwitch(SwitchRequest request, @Nullable String query, @Nullable Object expectedItem,
                                      @Nullable VersionSelection selection) {
        Track source = request.source();
        boolean handedToPicker = false;
        try {
            QueueAccess access = capturedQueue();
            Condition current = () -> pendingSwitch.get() == request && isCurrentTrack(source)
                    && access == capturedQueue() && access != null && access.patch_atvLocal()
                    && !JamMirror.active() && (selection == null || selection.source().matches(access)
                    && (movingVersion.get() == request || selection.current(access)));
            if (access == null || !current.ok()) {
                showSwitchMessage(source, "morphe_music_audio_video_switch_unavailable");
                return;
            }
            Object sourceItem = itemAt(access, access.patch_atvCurrentIndex());
            if (sourceItem == null || expectedItem != null && sourceItem != expectedItem || !source.id().equals(access.patch_atvVideoId(sourceItem))
                    || OfflineVideoExporter.isExportable(source.id())) {
                showSwitchMessage(source, "morphe_music_audio_video_switch_unavailable");
                return;
            }

            Object lane = access.patch_atvPrimaryLane();
            Condition sameItem = () -> current.ok() && access.patch_atvPrimaryLane() == lane
                    && itemAt(access, access.patch_atvCurrentIndex()) == sourceItem;
            long operation = request.operation();
            long cacheTicket = request.cacheTicket();
            Context context = Utils.getContext();
            AudioVideoSearch.Direction direction = request.toVideo()
                    ? AudioVideoSearch.Direction.VIDEO : AudioVideoSearch.Direction.AUDIO;
            if (selection != null && selection.pair() != null) {
                completeSwitch(request, access, sourceItem, sameItem, context,
                        new AudioVideoSearch.Result(AudioVideoSearch.Status.FOUND,
                                selection.pair().target(request.toVideo())), false, selection);
                return;
            }
            List<SmartVideoCache.Mapping> cached = selection != null ? List.of()
                    : SmartVideoCache.lookup(context, cacheTicket, source.id(), direction, operation);
            boolean persistedPair = !cached.isEmpty();
            BackgroundAudioVideoSearch.Warm warmed = query == null && cached.isEmpty()
                    && SmartVideoCache.current(cacheTicket)
                    ? BackgroundAudioVideoSearch.warmed(source.id(), cacheTicket, access, sourceItem) : null;
            if (selection == null && warmed != null && warmed.mapping() != null) cached = List.of(warmed.mapping());
            AudioVideoSearch search = new AudioVideoSearch(new AudioVideoSearchClient(sameItem, operation), sameItem, operation);
            SmartVideoCache.Mapping validatedCache = query != null || selection != null ? null
                    : search.revalidateCache(direction, cached, pair -> {
                        if (persistedPair) SmartVideoCache.invalidate(context, cacheTicket, pair, operation);
                    });
            boolean cacheHit = validatedCache != null && SmartVideoCache.current(cacheTicket);
            AudioVideoSearch.Result result;
            if (cacheHit) {
                result = new AudioVideoSearch.Result(AudioVideoSearch.Status.FOUND,
                        validatedCache.target(direction), validatedCache);
            } else {
                AudioVideoSearch.Recording local = readSourceMetadata(access, sourceItem, source.id(), source.type(),
                        request.durationMs(), operation, sameItem);
                if (selection == null) {
                    String known = SmartVideoCache.current(cacheTicket) ? switchedVersions.get(source.id()) : null;
                    result = search.discover(source.id(), source.type(), request.durationMs(), direction, known, local, query);
                } else {
                    result = search.discoverVersion(source.id(), source.type(), request.durationMs(), selection.goal(),
                            local, query, warmed == null ? null : warmed.version());
                }
            }
            debug(operation, () -> "search result=" + result.status() + " target=" + result.videoId());
            if (!sameItem.ok()) {
                debug(operation, () -> "queue skipped: operation changed");
                return;
            }
            if (!cacheHit && (!search.choices().isEmpty() || query != null
                    || result.status() == AudioVideoSearch.Status.NO_MATCH)) {
                Utils.runOnMainThread(() -> AudioVideoChoiceDialog.show(search.choices(), query, sameItem,
                        candidate -> Utils.runOnBackgroundThread(() -> {
                            try {
                                AudioVideoSearch.Result selected = search.confirmChoice(candidate, direction,
                                        new AudioVideoSearchClient(sameItem, request.operation()));
                                completeSwitch(request, access, sourceItem, sameItem, context, selected, false, selection);
                            } catch (Exception ex) {
                                Logger.printException(() -> "Manual audio/video selection failed", ex);
                            } finally {
                                releaseSwitch(request);
                            }
                        }),
                        keywords -> Utils.runOnBackgroundThread(() -> performSwitch(request, keywords, sourceItem, selection)),
                        () -> releaseSwitch(request)));
                handedToPicker = true;
                return;
            }
            completeSwitch(request, access, sourceItem, sameItem, context, result, cacheHit && persistedPair, selection);
        } catch (Exception ex) {
            debug(request.operation(), () -> "switch failed exception=" + ex.getClass().getSimpleName());
            showSwitchMessage(source, "morphe_music_audio_video_switch_unavailable");
        } finally {
            if (!handedToPicker) releaseSwitch(request);
        }
    }

    private static void releaseSwitch(SwitchRequest request) {
        choosingVersion.compareAndSet(request, null);
        pendingSwitch.compareAndSet(request, null);
    }

    private static void completeSwitch(SwitchRequest request, QueueAccess access, Object sourceItem,
                                       Condition current, Context context, AudioVideoSearch.Result result,
                                       boolean cacheHit, @Nullable VersionSelection selection) throws Exception {
        Track source = request.source();
        long cacheTicket = request.cacheTicket();
        long operation = request.operation();
        String target = result.videoId();
        if (target == null) {
            String message = switch (result.status()) {
                case NETWORK_ERROR -> "morphe_music_audio_video_switch_network_error";
                case HTTP_ERROR, CLIENT_ERROR, RESPONSE_TOO_LARGE, INVALID_JSON, SCHEMA_ERROR -> "morphe_music_audio_video_switch_api_error";
                case PARTIAL_NO_MATCH -> "morphe_music_audio_video_switch_partial_no_match";
                case TIMEOUT, BUDGET_EXHAUSTED -> "morphe_music_audio_video_switch_timeout";
                case METADATA_MISSING -> "morphe_music_audio_video_switch_metadata_missing";
                case AUTH_REQUIRED -> "morphe_music_audio_video_switch_verification_sign_in";
                case UNPLAYABLE -> "morphe_music_audio_video_switch_unavailable";
                case CANCELLED -> null;
                default -> request.toVideo() ? "morphe_music_audio_video_switch_no_video"
                        : "morphe_music_audio_video_switch_no_audio";
            };
            if (message != null) showSwitchMessage(source, message);
            return;
        }
        if (context == null || !current.ok()) return;
        Long offset = result.evidence() == null ? null : result.evidence().offsetMs();
        if (offset != null && !request.toVideo()) offset = offset == Long.MIN_VALUE ? null : -offset;
        if (selection != null && selection.pair() != null) offset = selection.pair().offset(request.toVideo());
        AtomicBoolean preparedVideo = new AtomicBoolean();
        AtomicBoolean fadeBusy = new AtomicBoolean();
        AtomicReference<QueueOccurrence> selectedOccurrence = new AtomicReference<>();
        boolean switched;
        do {
            if (Settings.CROSSFADE_ENABLED.isAvailable() && CrossfadePatch.isTransferInProgress()) {
                Object[] order = queueOrder(access);
                if (!waitForFade(request, () -> current.ok() && sameQueueOrder(order, access.patch_atvItems()))) return;
            }
            if (!current.ok()) return;
            fadeBusy.set(false);
            if (selection != null && !choosingVersion.compareAndSet(request, null)) return;
            if (selection != null) movingVersion.set(request);
            try {
                switched = AutoSongVersionPatch.switchManually(context, access, source.id(), target, sourceItem,
                        current, new ManualPlayback(request.toVideo(), offset, operation, request.dispatcher(),
                        preparedVideo, fadeBusy, selection == null ? null : selection.order(), selectedOccurrence));
                if (switched && selection != null && selectedOccurrence.get() != null
                        && selectedOccurrence.get().matches(capturedQueue()) && target.equals(VideoInformation.getVideoId())) {
                    VersionPair pair = selection.pair();
                    versionPair = pair == null ? new VersionPair(source.id(), target, offset, selectedOccurrence.get())
                            : new VersionPair(pair.headphones(), pair.picture(), pair.offsetToPicture(), selectedOccurrence.get());
                }
            } finally {
                if (selection != null) {
                    movingVersion.compareAndSet(request, null);
                    recheckVersionPair();
                    if (fadeBusy.get() && pendingSwitch.get() == request) choosingVersion.set(request);
                }
            }
        } while (!switched && fadeBusy.get());
        if (!switched && !current.ok()) return;
        boolean committed = switched;
        debug(operation, () -> "queue " + source.id() + " -> " + target + " confirmed=" + committed);
        if (!switched) {
            showSwitchMessage(source, "morphe_music_audio_video_switch_unavailable");
            return;
        }
        if (selection == null) confirmedFallbackId = target;
        Utils.runOnMainThread(() -> {
            if (operationIds.get() != operation || !Settings.ENABLE_AUDIO_VIDEO_SWITCH.get()
                    || capturedQueue() != access || !target.equals(VideoInformation.getVideoId())) return;
            Object dispatcher = request.dispatcher().get();
            if (selection != null) {
                if (dispatcher instanceof NativeModeAccess mode) mode.patch_atvPublishMode(request.toVideo());
                if (!request.toVideo() && Settings.CROSSFADE_ENABLED.isAvailable()) {
                    CrossfadePatch.onSmartHeadphones(target);
                }
            } else if (preparedVideo.get() && dispatcher instanceof CrossfadePatch.VideoToggleAccess toggle) {
                try {
                    toggle.patch_restoreVideoMode();
                } catch (RuntimeException ex) {
                    debug(operation, () -> "Failed to publish prepared video mode: " + ex.getClass().getSimpleName());
                }
            } else {
                publishNativeMode(dispatcher, request.toVideo());
            }
        });
        if (selection != null) return;
        rememberSwitch(cacheTicket, source.id(), target);
        if (result.evidence() != null) {
            if (cacheHit) SmartVideoCache.touch(context, cacheTicket, result.evidence(), operation);
            else SmartVideoCache.saveConfirmed(context, cacheTicket, result.evidence(), switched, operation);
        }
    }

    static void publishNativeMode(@Nullable Object dispatcher, boolean video) {
        if (!(dispatcher instanceof NativeModeAccess mode)) return;
        try {
            if (!(dispatcher instanceof CrossfadePatch.VideoToggleAccess current)
                    || current.patch_isAudioMode() == video) mode.patch_atvPublishMode(video);
        } catch (RuntimeException ex) {
            Logger.printDebug(() -> "SmartAVSwitch native mode publication failed: " + ex.getClass().getSimpleName());
        }
    }

    @Nullable
    private static AudioVideoSearch.Recording readSourceMetadata(QueueAccess access, Object sourceItem,
                                                                 String id, String type, long duration,
                                                                 long operation, Condition current) {
        if (!(sourceItem instanceof TrackMetadata item)) return null;
        AudioVideoSearch.Recording[] result = new AudioVideoSearch.Recording[1];
        try {
            runOnQueueExecutor(access.patch_atvExecutor(), 300, () -> {
                if (!current.ok() || itemAt(access, access.patch_atvCurrentIndex()) != sourceItem
                        || !id.equals(access.patch_atvVideoId(sourceItem))) return;
                String title = item.patch_atvTitle();
                String artist = item.patch_atvArtist();
                if (current.ok() && itemAt(access, access.patch_atvCurrentIndex()) == sourceItem
                        && id.equals(access.patch_atvVideoId(sourceItem))) {
                    List<AudioVideoSearch.Artist> credits = artist == null || artist.trim().isEmpty()
                            ? List.of() : List.of(new AudioVideoSearch.Artist(artist, ""));
                    result[0] = new AudioVideoSearch.Recording(id, title == null ? "" : title, credits,
                            "", "", "", "", false, type, duration, true);
                }
            });
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        } catch (Exception ex) {
            debug(operation, () -> "native queue metadata exception=" + ex.getClass().getSimpleName());
        }
        return result[0];
    }

    /** Receives original native player request headers before other request hooks mutate them. */
    public static void capturePlayerSession(String url, Map<String, String> headers) {
        AudioVideoSearchClient.capturePlayerSession(url, headers);
    }

    static void debug(long operation, Logger.LogMessage message) {
        Logger.printDebug(() -> "SmartAVSwitch op=" + operation + " " + message.buildMessageString());
    }

    private static void showSwitchMessage(Track source, String message) {
        Utils.runOnMainThread(() -> {
            if (isCurrentTrack(source)) Utils.showToastShort(StringRef.str(message));
        });
    }

    @Nullable
    static QueueAccess capturedQueue() {
        return queue.get();
    }

    static void notifyQueueChanged() {
        recheckVersionPair();
        signalPlaybackChange();
        BackgroundAudioVideoSearch.refresh();
        AudioVideoChoiceDialog.scheduleRecheck();
    }

    static void rememberSwitch(long cacheTicket, String firstId, String secondId) {
        SmartVideoCache.remember(cacheTicket, () -> {
            switchedVersions.put(firstId, secondId);
            switchedVersions.put(secondId, firstId);
        });
    }

    static void clearRamMappings() {
        switchedVersions.clear();
    }

    record ManualPlayback(boolean toVideo, @Nullable Long offset, long operation,
                          WeakReference<Object> dispatcher, AtomicBoolean preparedVideo, AtomicBoolean fadeBusy,
                          @Nullable Object[] versionOrder, AtomicReference<QueueOccurrence> selectedOccurrence) {
        boolean version() {
            return versionOrder != null;
        }
    }

    static boolean switchInQueue(
            Context context,
            @Nullable QueueAccess access,
            String currentId,
            String targetId,
            @Nullable Object expectedSource,
            Condition stillCurrent,
            @Nullable ManualPlayback manual
    ) {
        if (access == null) return false;
        boolean crossfadeHeld = false;
        boolean videoConfirmed = false;
        Executor executor = access.patch_atvExecutor();
        Object[] inserted = new Object[1];
        int[] insertionSlot = {-1};
        boolean[] dispatched = {false};
        try {
            if (!access.patch_atvLocal() || !stillCurrent.ok()) {
                Logger.printDebug(() -> "audio/video switch: queue is not local");
                return false;
            }
            if (executor == null) return false;
            Object versionLane = manual != null && manual.version() ? access.patch_atvPrimaryLane() : null;
            boolean coordinateCrossfade = manual != null && Settings.CROSSFADE_ENABLED.isAvailable();
            if (coordinateCrossfade) {
                if (!CrossfadePatch.canStartSmartSwitch()) {
                    manual.fadeBusy().set(CrossfadePatch.isTransferInProgress());
                    return false;
                }
                CrossfadePatch.startSmartSwitch(currentId, targetId);
                crossfadeHeld = true;
            }

            byte[] command = QueueCommand.encode(targetId, true);
            int[] queuedIndex = {-1};
            Object[] sourceItem = new Object[1];
            Object[][] original = new Object[1][];
            runOnQueueExecutor(executor, () -> {
                if (!stillCurrent.ok()) return;
                Object[] items = access.patch_atvItems();
                int index = access.patch_atvCurrentIndex();
                if (items == null || index < 0 || index >= items.length) return;
                if ((expectedSource != null && items[index] != expectedSource)
                        || !currentId.equals(access.patch_atvVideoId(items[index]))) {
                    Logger.printDebug(
                            () -> "audio/video switch: current queue item is not " + currentId);
                    return;
                }
                if (expectedSource != null && index + 1 < items.length
                        && targetId.equals(access.patch_atvVideoId(items[index + 1]))) {
                    // The target was already present. Advancing and removing the source would
                    // change the queue with no newly inserted item to replace it.
                    return;
                }
                if (manual != null) {
                    if (manual.version() && (access.patch_atvPrimaryLane() != versionLane
                            || !sameQueueOrder(manual.versionOrder(), items))) return;
                    for (Object item : items) {
                        if (item != null && targetId.equals(access.patch_atvVideoId(item))) return;
                    }
                    original[0] = items.clone();
                }
                if (coordinateCrossfade && CrossfadePatch.isTransferInProgress()) {
                    manual.fadeBusy().set(true);
                    return;
                }
                if (manual != null && manual.version()) {
                    Object handler = manual.dispatcher().get();
                    if (!(handler instanceof NativeSilentModeAccess mode)
                            || handler instanceof NativeClickAccess click && !click.patch_atvCanSwitchNatively()) return;
                    mode.patch_atvSetModeSilently(manual.toVideo());
                    manual.preparedVideo().set(true);
                } else if (coordinateCrossfade && manual.toVideo() && Settings.CROSSFADE_ENABLED.get()
                        && manual.dispatcher().get() instanceof CrossfadePatch.VideoToggleAccess toggle) {
                    manual.preparedVideo().set(CrossfadePatch.prepareSmartVideoLoad(toggle));
                }
                access.patch_atvEnqueue(command);
                sourceItem[0] = items[index];
                queuedIndex[0] = index;
            });
            final int index = queuedIndex[0];
            if (index < 0) return false;

            if (!await(() -> !stillCurrent.ok()
                            || access.patch_atvCurrentIndex() != index
                            || targetId.equals(videoAt(access, index + 1)), 2_000)) {
                Logger.printDebug(() -> "audio/video switch: counterpart was not queued next");
                return false;
            }

            AudioVideoSwitchPlayback.Transition[] transition = new AudioVideoSwitchPlayback.Transition[1];
            runOnQueueExecutor(executor, () -> {
                Object next = itemAt(access, index + 1);
                if (next == null || !targetId.equals(access.patch_atvVideoId(next))) return;
                // Establish ownership before checking selection, so a cancelled operation can undo its insertion.
                if (manual != null) {
                    if (capturedQueue() != access || !onlyInserted(original[0], access.patch_atvItems(), index + 1, next)) return;
                    inserted[0] = next;
                    insertionSlot[0] = index + 1;
                }
                if (access.patch_atvCurrentIndex() != index || itemAt(access, index) != sourceItem[0]
                        || !stillCurrent.ok()) return;
                inserted[0] = next;
                if (manual != null) {
                    transition[0] = AudioVideoSwitchPlayback.capture(currentId, targetId, manual.offset(), manual.operation());
                    if (transition[0] == null || !stillCurrent.ok()) return;
                    dispatched[0] = true; // A failed Binder call may have been delivered.
                    transition[0].dispatch();
                } else {
                    dispatched[0] = dispatchMediaKeyEvent(context);
                }
            });
            if (!dispatched[0]) return false;
            Condition exactTarget = () -> capturedQueue() == access && access.patch_atvLocal() && !JamMirror.active()
                    && (manual == null || !manual.version() || access.patch_atvPrimaryLane() == versionLane)
                    && itemAt(access, access.patch_atvCurrentIndex()) == inserted[0]
                    && targetId.equals(VideoInformation.getVideoId());
            if (!await(
                    () -> access.patch_atvCurrentIndex() == index + 1
                            && itemAt(access, index + 1) == inserted[0]
                            && (manual == null || exactTarget.ok()),
                    3_000
            )) {
                Logger.printDebug(() -> "audio/video switch: playback did not advance to " + targetId);
                return false;
            }

            boolean queueConfirmed = finishSwitch(access, executor, index, sourceItem[0], targetId,
                    manual != null, inserted[0]);
            videoConfirmed = manual != null && manual.toVideo() && exactTarget.ok();
            if (manual != null && transition[0] != null && exactTarget.ok()) {
                transition[0].synchronize(() -> operationIds.get() == manual.operation()
                        && Settings.ENABLE_AUDIO_VIDEO_SWITCH.get() && exactTarget.ok());
            }
            boolean committed = queueConfirmed && (manual == null || exactTarget.ok());
            if (committed && manual != null && manual.version()) {
                QueueOccurrence occurrence = QueueOccurrence.capture(access);
                if (occurrence != null && occurrence.item() == inserted[0] && occurrence.index() == index
                        && sameWithReplacement(manual.versionOrder(), access.patch_atvItems(), index, inserted[0])) {
                    manual.selectedOccurrence().set(occurrence);
                }
            }
            return committed;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return false;
        } catch (Exception ex) {
            Logger.printException(() -> "switchInQueue failure", ex);
            return false;
        } finally {
            if (manual != null && (!dispatched[0] || manual.version()) && manual.preparedVideo().get()
                    && executor != null) {
                try {
                    runOnQueueExecutor(executor, 500, () -> {
                        if (capturedQueue() != access || !currentId.equals(VideoInformation.getVideoId())
                                || expectedSource != itemAt(access, access.patch_atvCurrentIndex())) return;
                        Object handler = manual.dispatcher().get();
                        if (manual.version() && handler instanceof NativeSilentModeAccess mode) {
                            mode.patch_atvSetModeSilently(!manual.toVideo());
                        } else if (stillCurrent.ok() && handler instanceof CrossfadePatch.VideoToggleAccess toggle) {
                            toggle.patch_forceAudioModeSilent();
                        }
                    });
                } catch (Exception ex) {
                    debug(manual.operation(), () -> "Could not restore the original load mode");
                }
            }
            if (crossfadeHeld) CrossfadePatch.finishSmartSwitch(currentId, targetId, videoConfirmed);
            if (manual != null && !dispatched[0] && executor != null && inserted[0] != null) {
                try {
                    runOnQueueExecutor(executor, 500, () -> {
                        if (capturedQueue() != access || !access.patch_atvLocal() || JamMirror.active()) return;
                        int selected = access.patch_atvCurrentIndex();
                        if (selected >= 0 && itemAt(access, selected) != inserted[0]
                                && itemAt(access, insertionSlot[0]) == inserted[0]) access.patch_atvRemove(inserted[0]);
                    });
                } catch (Exception ex) {
                    debug(manual.operation(), () -> "queue pre-dispatch cleanup deferred: " + ex.getClass().getSimpleName());
                }
            }
        }
    }

    @Nullable
    private static Object[] queueOrder(QueueAccess access) {
        Object[] items = access.patch_atvItems();
        return items == null ? null : items.clone();
    }

    static boolean sameQueueOrder(@Nullable Object[] before, @Nullable Object[] after) {
        if (before == null || after == null || before.length != after.length) return false;
        for (int i = 0; i < before.length; i++) {
            if (before[i] != after[i]) return false;
        }
        return true;
    }

    static boolean sameWithReplacement(Object[] before, @Nullable Object[] after, int index, Object replacement) {
        if (after == null || before.length != after.length || index < 0 || index >= before.length) return false;
        for (int i = 0; i < before.length; i++) {
            if (after[i] != (i == index ? replacement : before[i])) return false;
        }
        return true;
    }

    static boolean onlyInserted(Object[] before, Object[] after, int position, Object inserted) {
        if (before == null || after == null || position < 0 || position > before.length
                || after.length != before.length + 1 || after[position] != inserted) return false;
        for (int i = 0; i < before.length; i++) {
            if (before[i] != after[i < position ? i : i + 1]) return false;
        }
        return true;
    }

    static boolean finishSwitch(QueueAccess access, Executor executor, int index, Object source,
                                String targetId, boolean verifyPlayer) throws Exception {
        return finishSwitch(access, executor, index, source, targetId, verifyPlayer, null);
    }

    private static boolean finishSwitch(QueueAccess access, Executor executor, int index, Object source,
                                        String targetId, boolean verifyPlayer, @Nullable Object expectedTarget) throws Exception {
        Object[] target = new Object[1];
        runOnQueueExecutor(executor, () -> {
            if (capturedQueue() != access || !access.patch_atvLocal()
                    || access.patch_atvCurrentIndex() != index + 1
                    || itemAt(access, index) != source
                    || verifyPlayer && (JamMirror.active() || !targetId.equals(VideoInformation.getVideoId()))) return;
            Object next = itemAt(access, index + 1);
            if (next == null || expectedTarget != null && next != expectedTarget
                    || !targetId.equals(access.patch_atvVideoId(next))) return;
            access.patch_atvRemove(source);
            target[0] = next;
        });
        return target[0] != null && await(() -> {
            if (capturedQueue() != access || !access.patch_atvLocal()
                    || verifyPlayer && (JamMirror.active() || !targetId.equals(VideoInformation.getVideoId()))) return false;
            Object[] items = access.patch_atvItems();
            int selected = access.patch_atvCurrentIndex();
            if (items == null || selected < 0 || selected >= items.length || items[selected] != target[0]) return false;
            for (Object item : items) {
                if (item == source) return false;
            }
            return true;
        }, 500);
    }

    @Nullable
    private static Object itemAt(QueueAccess access, int index) {
        Object[] items = access.patch_atvItems();
        return items == null || index < 0 || index >= items.length ? null : items[index];
    }

    static String videoAt(QueueAccess access, int index) {
        Object item = itemAt(access, index);
        return item == null ? null : access.patch_atvVideoId(item);
    }

    /** Native queue mutations only ever run on YouTube Music's own queue executor. */
    static void runOnQueueExecutor(Executor executor, Runnable task) throws Exception {
        runOnQueueExecutor(executor, 5_000, task);
    }

    private static void runOnQueueExecutor(Executor executor, long timeoutMs, Runnable task) throws Exception {
        FutureTask<Void> queued = new FutureTask<>(task, null);
        executor.execute(queued);
        try {
            queued.get(timeoutMs, TimeUnit.MILLISECONDS);
        } finally {
            queued.cancel(false);
        }
    }

    /**
     * Waits for the condition, checks again whenever the queue changes.
     */
    static boolean await(Condition condition, long timeoutMs) {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
        while (true) {
            try {
                if (condition.ok()) return true;
            } catch (Exception ex) {
                Logger.printException(() -> "audio/video switch: queue poll failed", ex);
                return false;
            }
            long remaining = deadline - System.nanoTime();
            if (remaining <= 0) return false;
            try {
                synchronized (queueChanged) {
                    queueChanged.wait(Math.min(Math.max(1, TimeUnit.NANOSECONDS.toMillis(remaining)),
                            MAX_WAIT_FOR_QUEUE_CHANGE_MILLISECONDS));
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
    }

    /**
     * Dispatches a media key event via AudioManager. This is the same mechanism used by Bluetooth
     * headsets and does not require any special permissions. Both ACTION_DOWN and ACTION_UP are
     * sent, as some players ignore events without a matching up event.
     */
    private static boolean dispatchMediaKeyEvent(Context context) {
        if (context.getSystemService(Context.AUDIO_SERVICE) instanceof AudioManager audioManager) {
            try {
                long now = SystemClock.uptimeMillis();
                audioManager.dispatchMediaKeyEvent(
                        new KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_NEXT, 0));
                audioManager.dispatchMediaKeyEvent(
                        new KeyEvent(now, now, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_NEXT, 0));
                return true;
            } catch (Exception ex) {
                Logger.printDebug(() -> "SmartAVSwitch dispatch exception=" + ex.getClass().getSimpleName());
            }
        }
        return false;
    }

    // Used by AutoSongVersion's existing search. Keep its normalization behavior.
    static String normalize(String value) {
        if (value == null) return "";
        return value.replaceAll("\\s*[(\\[].*?[)\\]]", " ").toLowerCase(Locale.ROOT)
                .replaceAll("[^\\p{L}\\p{N} ]+", " ").replaceAll("\\s+", " ").trim();
    }

    static String musicVideoType(JSONObject endpoint) {
        JSONObject configs = endpoint.optJSONObject("watchEndpointMusicSupportedConfigs");
        if (configs == null) return "";
        JSONObject musicConfig = configs.optJSONObject("watchEndpointMusicConfig");
        return musicConfig == null ? "" : musicConfig.optString("musicVideoType", "");
    }

    static boolean isPlayableResponse(String videoId, JSONObject response) {
        JSONObject playability = response.optJSONObject("playabilityStatus");
        JSONObject details = response.optJSONObject("videoDetails");
        return playability != null && "OK".equals(playability.optString("status"))
                && details != null && videoId.equals(details.optString("videoId"))
                && !details.optBoolean("isLiveContent") && !details.optBoolean("isLive")
                && !details.optBoolean("isUpcoming");
    }
}
