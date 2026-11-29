/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3471
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.content.ContextWrapper;
import android.view.View;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import app.morphe.extension.music.patches.lyrics.LyricsTestEnv;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.music.shared.VideoInformation;
import app.morphe.extension.shared.settings.BooleanSetting;

public class EnableAudioVideoSwitchPatchTest {
    private static final String AUDIO_ID = "A1234567890";
    private static final String VIDEO_ID = "V1234567890";

    @BeforeClass
    public static void initializeSettings() {
        LyricsTestEnv.bootstrap();
    }

    @Before
    public void enable() {
        BooleanSetting.privateSetValue(Settings.ENABLE_AUDIO_VIDEO_SWITCH, true);
    }

    @After
    public void reset() {
        BooleanSetting.privateSetValue(Settings.ENABLE_AUDIO_VIDEO_SWITCH, false);
        EnableAudioVideoSwitchPatch.resetCurrentTrack();
        VideoInformation.setVideoId("");
    }

    @Test
    public void eligibleTrackKeepsNativeLinkedClickAndDisabledSettingKeepsStock() {
        VideoInformation.setVideoId(AUDIO_ID);
        EnableAudioVideoSwitchPatch.setCurrentTrack(AUDIO_ID, EnableAudioVideoSwitchPatch.AUDIO_TYPE);
        assertTrue(EnableAudioVideoSwitchPatch.canHandlePillClick());
        assertFalse(EnableAudioVideoSwitchPatch.handlePillClick(null, true, true, true));
        assertTrue(EnableAudioVideoSwitchPatch.handlePillClick(null, true, true, true));

        BooleanSetting.privateSetValue(Settings.ENABLE_AUDIO_VIDEO_SWITCH, false);
        assertFalse(EnableAudioVideoSwitchPatch.canHandlePillClick());
        assertFalse(EnableAudioVideoSwitchPatch.handlePillClick(null, false, false, true));
    }

    @Test
    public void eligiblePillRemovesStockDimmingAndRestoresNativeAlphaWhenDisabled() {
        VideoInformation.setVideoId(AUDIO_ID);
        EnableAudioVideoSwitchPatch.setCurrentTrack(AUDIO_ID, EnableAudioVideoSwitchPatch.AUDIO_TYPE);
        TestPill pill = new TestPill();
        EnableAudioVideoSwitchPatch.applyPillAlpha(pill, 0.4f);
        assertEquals(1.0f, pill.alpha, 0.0f);

        BooleanSetting.privateSetValue(Settings.ENABLE_AUDIO_VIDEO_SWITCH, false);
        EnableAudioVideoSwitchPatch.applyPillAlpha(pill, 0.4f);
        assertEquals(0.4f, pill.alpha, 0.0f);
    }

    @Test
    public void modelChangeAndPlayerRecreationDiscardOldMusicEligibility() {
        VideoInformation.setVideoId(VIDEO_ID);
        EnableAudioVideoSwitchPatch.setCurrentTrack(VIDEO_ID, EnableAudioVideoSwitchPatch.VIDEO_TYPE);
        assertTrue(EnableAudioVideoSwitchPatch.canHandlePillClick());

        VideoInformation.setVideoId(AUDIO_ID);
        assertFalse(EnableAudioVideoSwitchPatch.canHandlePillClick());
        EnableAudioVideoSwitchPatch.setCurrentTrack(AUDIO_ID, EnableAudioVideoSwitchPatch.AUDIO_TYPE);
        assertTrue(EnableAudioVideoSwitchPatch.canHandlePillClick());

        EnableAudioVideoSwitchPatch.resetCurrentTrack();
        assertFalse(EnableAudioVideoSwitchPatch.canHandlePillClick());
    }

    @Test
    public void podcastLiveAndUnknownMetadataKeepStock() {
        VideoInformation.setVideoId(AUDIO_ID);
        for (String type : new String[] {
                "MUSIC_VIDEO_TYPE_PODCAST_EPISODE", "MUSIC_VIDEO_TYPE_LIVE_STREAM", null
        }) {
            EnableAudioVideoSwitchPatch.setCurrentTrack(AUDIO_ID, type);
            assertFalse(EnableAudioVideoSwitchPatch.canHandlePillClick());
            assertFalse(EnableAudioVideoSwitchPatch.handlePillClick(null, false, false, true));
        }
    }

    @Test
    public void tintUsesNativeSelectedAndUnselectedPaletteForMusicOnly() {
        TestPill pill = new TestPill();
        VideoInformation.setVideoId(AUDIO_ID);
        EnableAudioVideoSwitchPatch.setCurrentTrack(AUDIO_ID, EnableAudioVideoSwitchPatch.OFFICIAL_MUSIC_TYPE);
        assertTrue(EnableAudioVideoSwitchPatch.renderPillAvailable(pill, false));

        VideoInformation.setVideoId(VIDEO_ID);
        assertFalse(EnableAudioVideoSwitchPatch.renderPillAvailable(pill, false));
        assertTrue(EnableAudioVideoSwitchPatch.renderPillAvailable(pill, true));

        EnableAudioVideoSwitchPatch.setCurrentTrack(VIDEO_ID, EnableAudioVideoSwitchPatch.USER_MUSIC_TYPE);
        assertTrue(EnableAudioVideoSwitchPatch.renderPillAvailable(pill, false));
        BooleanSetting.privateSetValue(Settings.ENABLE_AUDIO_VIDEO_SWITCH, false);
        assertFalse(EnableAudioVideoSwitchPatch.renderPillAvailable(pill, false));
    }

    @Test
    public void crossfadeSuspendsOnlyForSwitchAndActualVideo() {
        boolean preference = Settings.CROSSFADE_ENABLED.get();
        VideoInformation.setVideoId(AUDIO_ID);
        assertFalse(CrossfadePatch.smartSwitchSuspended());
        CrossfadePatch.startSmartSwitch(AUDIO_ID, VIDEO_ID);
        assertTrue(CrossfadePatch.smartSwitchSuspended());
        CrossfadePatch.finishSmartSwitch(AUDIO_ID, VIDEO_ID, false);
        assertFalse(CrossfadePatch.smartSwitchSuspended());

        CrossfadePatch.startSmartSwitch(AUDIO_ID, VIDEO_ID);
        VideoInformation.setVideoId(VIDEO_ID);
        CrossfadePatch.finishSmartSwitch(AUDIO_ID, VIDEO_ID, true);
        assertTrue(CrossfadePatch.smartSwitchSuspended());
        VideoInformation.setVideoId(AUDIO_ID);
        CrossfadePatch.onSmartTrack(AUDIO_ID, true);
        assertFalse(CrossfadePatch.smartSwitchSuspended());
        assertEquals(preference, Settings.CROSSFADE_ENABLED.get());
    }

    @Test
    public void autoSongVersionProtectsNativeManualVideoUntilTrackChanges() {
        VideoInformation.setVideoId(AUDIO_ID);
        EnableAudioVideoSwitchPatch.setCurrentTrack(AUDIO_ID, EnableAudioVideoSwitchPatch.AUDIO_TYPE);
        assertFalse(EnableAudioVideoSwitchPatch.handlePillClick(null, true, true, true));
        VideoInformation.setVideoId(VIDEO_ID);
        EnableAudioVideoSwitchPatch.setCurrentTrack(VIDEO_ID, EnableAudioVideoSwitchPatch.VIDEO_TYPE);
        assertTrue(AutoSongVersionPatch.protectsManualChoice(VIDEO_ID));
        VideoInformation.setVideoId(AUDIO_ID);
        assertFalse(AutoSongVersionPatch.protectsManualChoice(VIDEO_ID));
    }

    @Test
    public void publishesBothDirectionsThroughTheNativeModeProvider() {
        java.util.List<Boolean> modes = new java.util.ArrayList<>();
        EnableAudioVideoSwitchPatch.NativeModeAccess provider = modes::add;
        EnableAudioVideoSwitchPatch.publishNativeMode(provider, true);
        EnableAudioVideoSwitchPatch.publishNativeMode(provider, false);
        assertEquals(java.util.List.of(true, false), modes);
    }

    @Test
    public void playbackSyncHandlesBothOffsetsAndNeverSeeksPastTheEnd() {
        assertEquals(42_000, AudioVideoSwitchPlayback.targetPosition(30_000, 12_000L, 80_000));
        assertEquals(30_000, AudioVideoSwitchPlayback.targetPosition(42_000, -12_000L, 60_000));
        assertEquals(42_000, AudioVideoSwitchPlayback.targetPosition(42_000, null, 60_000));
        assertEquals(39_500, AudioVideoSwitchPlayback.targetPosition(49_000, null, 40_000));
        assertEquals(0, AudioVideoSwitchPlayback.targetPosition(5_000, -12_000L, 60_000));
        assertEquals(-1, AudioVideoSwitchPlayback.targetPosition(30_000, null, 0));
    }

    @Test
    public void playbackSyncOnlyCorrectsAnObservedStateMismatch() {
        int paused = android.media.session.PlaybackState.STATE_PAUSED;
        int playing = android.media.session.PlaybackState.STATE_PLAYING;
        int none = android.media.session.PlaybackState.STATE_NONE;
        assertEquals(none, AudioVideoSwitchPlayback.playbackCorrection(paused, paused));
        assertEquals(none, AudioVideoSwitchPlayback.playbackCorrection(playing, playing));
        assertEquals(paused, AudioVideoSwitchPlayback.playbackCorrection(paused, playing));
        assertEquals(playing, AudioVideoSwitchPlayback.playbackCorrection(playing, paused));
    }

    @Test
    public void rejectsUnplayableMismatchedAndLiveTargetResponses() throws Exception {
        JSONObject status = new JSONObject().put("status", "OK");
        JSONObject details = new JSONObject().put("videoId", VIDEO_ID);
        JSONObject response = new JSONObject().put("playabilityStatus", status).put("videoDetails", details);
        assertTrue(EnableAudioVideoSwitchPatch.isPlayableResponse(VIDEO_ID, response));
        assertFalse(EnableAudioVideoSwitchPatch.isPlayableResponse(AUDIO_ID, response));

        details.put("isLiveContent", true);
        assertFalse(EnableAudioVideoSwitchPatch.isPlayableResponse(VIDEO_ID, response));

        details.remove("isLiveContent");
        status.put("status", "LOGIN_REQUIRED");
        assertFalse(EnableAudioVideoSwitchPatch.isPlayableResponse(VIDEO_ID, response));
        assertFalse(EnableAudioVideoSwitchPatch.isPlayableResponse(VIDEO_ID, new JSONObject()));
    }

    @Test
    public void repeatedPillClicksShareOneRequestAndTrackChangeDiscardsIt() throws Exception {
        CountDownLatch workerEntered = new CountDownLatch(1);
        CountDownLatch releaseWorker = new CountDownLatch(1);
        AtomicInteger queueChecks = new AtomicInteger();
        TestQueue queue = new TestQueue(Runnable::run) {
            @Override
            public boolean patch_atvLocal() {
                queueChecks.incrementAndGet();
                workerEntered.countDown();
                try {
                    assertTrue(releaseWorker.await(5, TimeUnit.SECONDS));
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                }
                return false;
            }
        };

        EnableAudioVideoSwitchPatch.capture(queue);
        VideoInformation.setVideoId(AUDIO_ID);
        EnableAudioVideoSwitchPatch.setCurrentTrack(AUDIO_ID, EnableAudioVideoSwitchPatch.AUDIO_TYPE);
        try {
            assertTrue(EnableAudioVideoSwitchPatch.handlePillClick(null, true, false, true));
            assertTrue(workerEntered.await(5, TimeUnit.SECONDS));
            for (int i = 0; i < 10; i++) {
                assertTrue(EnableAudioVideoSwitchPatch.handlePillClick(null, true, false, true));
            }
            assertEquals(1, queueChecks.get());
        } finally {
            VideoInformation.setVideoId(VIDEO_ID);
            EnableAudioVideoSwitchPatch.setCurrentTrack(VIDEO_ID, EnableAudioVideoSwitchPatch.VIDEO_TYPE);
            releaseWorker.countDown();
        }
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (EnableAudioVideoSwitchPatch.handlePillClick(null, true, true, false)) {
            assertTrue("Pending switch did not finish", System.nanoTime() < deadline);
            Thread.sleep(10);
        }
        assertEquals(0, queue.enqueued);
    }

    @Test
    public void onlyOneInsertionMayChangeTheQueueBeforeDispatch() {
        Object before = new Object();
        Object source = new Object();
        Object after = new Object();
        Object target = new Object();
        Object[] original = {before, source, after};
        assertTrue(EnableAudioVideoSwitchPatch.onlyInserted(original,
                new Object[]{before, source, target, after}, 2, target));
        assertFalse(EnableAudioVideoSwitchPatch.onlyInserted(original,
                new Object[]{after, source, target, before}, 2, target));
        assertFalse(EnableAudioVideoSwitchPatch.onlyInserted(original,
                new Object[]{before, source, target, after, target}, 2, target));
    }

    @Test
    public void crossfadePreparesVideoLoadSilentlyWhileTheSourceIsPlaying() {
        AtomicBoolean audioMode = new AtomicBoolean(true);
        AtomicInteger broadcasts = new AtomicInteger();
        CrossfadePatch.VideoToggleAccess toggle = new CrossfadePatch.VideoToggleAccess() {
            @Override public boolean patch_isAudioMode() { return audioMode.get(); }
            @Override public void patch_forceAudioModeSilent() { audioMode.set(true); }
            @Override public void patch_restoreVideoModeSilent() { audioMode.set(false); }
            @Override public void patch_restoreVideoMode() { broadcasts.incrementAndGet(); }
        };
        assertTrue(CrossfadePatch.prepareSmartVideoLoad(toggle));
        assertFalse(audioMode.get());
        assertFalse(CrossfadePatch.prepareSmartVideoLoad(toggle));
        assertEquals(0, broadcasts.get());
    }

    @Test
    public void busyCrossfadeWaitsForSignalAndCancelsWithStaleSource() throws Exception {
        AtomicBoolean valid = new AtomicBoolean(true);
        AtomicBoolean fading = new AtomicBoolean(true);
        for (boolean cancel : new boolean[]{false, true}) {
            fading.set(true);
            valid.set(true);
            CountDownLatch checked = new CountDownLatch(1);
            var task = new java.util.concurrent.FutureTask<>(() -> EnableAudioVideoSwitchPatch.awaitTransferEnd(
                    valid::get, () -> { checked.countDown(); return fading.get(); }));
            Thread worker = new Thread(task);
            worker.setDaemon(true);
            worker.start();
            try {
                assertTrue(checked.await(2, TimeUnit.SECONDS));
                assertFalse(task.isDone());
                if (cancel) valid.set(false);
                else fading.set(false);
                EnableAudioVideoSwitchPatch.signalPlaybackChange();
                assertEquals(!cancel, task.get(2, TimeUnit.SECONDS));
            } finally {
                worker.interrupt();
            }
        }
    }

    @Test
    public void waitingSnapshotRejectsReorderingEvenWhenTheSourceSurvives() {
        Object source = new Object(), next = new Object(), later = new Object();
        assertTrue(EnableAudioVideoSwitchPatch.sameQueueOrder(
                new Object[]{source, next, later}, new Object[]{source, next, later}));
        assertFalse(EnableAudioVideoSwitchPatch.sameQueueOrder(
                new Object[]{source, next, later}, new Object[]{source, later, next}));
        assertFalse(EnableAudioVideoSwitchPatch.sameQueueOrder(
                new Object[]{source, next}, new Object[]{source, next, later}));
    }

    @Test
    public void backgroundDefaultsOffAndYieldingDoesNotDuplicateTheCurrentItem() {
        assertFalse(BackgroundAudioVideoSearch.isPatchIncluded());
        assertFalse(Settings.BACKGROUND_AUDIO_VIDEO_SEARCH.get());
        Object queue = new Object(), lane = new Object(), item = new Object();
        long ticket = SmartVideoCache.ticket();
        AtomicBoolean current = new AtomicBoolean(true);
        var source = new BackgroundAudioVideoSearch.Source(AUDIO_ID, EnableAudioVideoSwitchPatch.AUDIO_TYPE,
                180_000, ticket, queue, lane, item, current::get);
        var sameOccurrence = new BackgroundAudioVideoSearch.Source(AUDIO_ID, EnableAudioVideoSwitchPatch.AUDIO_TYPE,
                181_000, ticket, queue, lane, item, current::get);
        var newOccurrence = new BackgroundAudioVideoSearch.Source(AUDIO_ID, EnableAudioVideoSwitchPatch.AUDIO_TYPE,
                180_000, ticket, queue, lane, new Object(), current::get);
        assertFalse(BackgroundAudioVideoSearch.canSchedule(sameOccurrence, source, false));
        assertFalse(BackgroundAudioVideoSearch.canSchedule(newOccurrence, source, true));
        assertTrue(BackgroundAudioVideoSearch.canSchedule(newOccurrence, source, false));
        var work = new BackgroundAudioVideoSearch.Work(source);
        assertFalse(work.canContinue(false, false));
        assertFalse(work.canContinue(true, true));
        assertTrue(work.canContinue(true, false));
        current.set(false);
        assertFalse(work.canContinue(true, false));
        current.set(true);
        work.cancelled = true;
        assertFalse(work.canContinue(true, false));
    }

    @Test
    public void headphonesOnAnExistingVideoRevealThePictureDirectly() {
        VideoInformation.setVideoId(VIDEO_ID);
        EnableAudioVideoSwitchPatch.setCurrentTrack(VIDEO_ID, EnableAudioVideoSwitchPatch.VIDEO_TYPE);
        AtomicBoolean videoMode = new AtomicBoolean();
        EnableAudioVideoSwitchPatch.NativeModeAccess nativeMode = videoMode::set;
        assertTrue(EnableAudioVideoSwitchPatch.handlePillClick(nativeMode, true, true, true));
        assertTrue(videoMode.get());
        assertEquals(VIDEO_ID, VideoInformation.getVideoId());
    }

    @Test
    public void reversibleVideoPairKeepsOriginalIdAndOppositeOffsetsAcrossHandoffs() {
        TestQueue first = new TestQueue(Runnable::run);
        var occurrence = EnableAudioVideoSwitchPatch.QueueOccurrence.capture(first);
        var pair = new EnableAudioVideoSwitchPatch.VersionPair(AUDIO_ID, VIDEO_ID, 10_000L, occurrence);
        for (int i = 0; i < 3; i++) {
            assertEquals(VIDEO_ID, pair.target(true));
            assertEquals(AUDIO_ID, pair.target(false));
            assertEquals(95_000, 85_000 + pair.offset(true));
            assertEquals(120_000, 130_000 + pair.offset(false));
        }
        assertTrue(pair.at().matches(first));
        assertFalse(pair.at().matches(new TestQueue(Runnable::run)));
        assertFalse(pair.has("unrelated01"));
        var unknown = new EnableAudioVideoSwitchPatch.VersionPair(AUDIO_ID, VIDEO_ID, null, occurrence);
        org.junit.Assert.assertNull(unknown.offset(false));
    }

    @Test
    public void versionCommitRequiresTheSameSlotAndUnchangedNeighbours() {
        Object previous = new Object(), original = new Object(), target = new Object(), next = new Object();
        Object[] before = {previous, original, next};
        assertTrue(EnableAudioVideoSwitchPatch.sameWithReplacement(before, new Object[]{previous, target, next}, 1, target));
        assertFalse(EnableAudioVideoSwitchPatch.sameWithReplacement(before, new Object[]{next, target, previous}, 1, target));
        assertFalse(EnableAudioVideoSwitchPatch.sameWithReplacement(before, new Object[]{previous, original, next}, 1, target));
    }

    @Test
    public void queueMutationRechecksRequestOnExecutor() {
        AtomicBoolean current = new AtomicBoolean(true);
        TestQueue queue = new TestQueue(task -> {
            current.set(false);
            task.run();
        });
        assertFalse(EnableAudioVideoSwitchPatch.switchInQueue(
                new ContextWrapper(null), queue, AUDIO_ID, VIDEO_ID, queue.item, current::get, null));
        assertEquals(0, queue.enqueued);
    }

    @Test
    public void repeatedVideoIdCannotReplaceAnotherQueueOccurrence() {
        TestQueue queue = new TestQueue(Runnable::run);
        Object previousOccurrence = new Object();
        assertFalse(EnableAudioVideoSwitchPatch.switchInQueue(
                new ContextWrapper(null), queue, AUDIO_ID, VIDEO_ID, previousOccurrence, () -> true, null));
        assertEquals(0, queue.enqueued);
    }

    @Test
    public void queueFinishRequiresPlaybackAndRemovalOfTheExactSource() throws Exception {
        for (boolean removes : new boolean[] {false, true}) {
            Object target = new Object();
            AtomicBoolean removed = new AtomicBoolean();
            TestQueue queue = new TestQueue(Runnable::run) {
                @Override public int patch_atvCurrentIndex() { return removed.get() ? 0 : 1; }
                @Override public Object[] patch_atvItems() {
                    return removed.get() ? new Object[] {target} : new Object[] {item, target};
                }
                @Override public String patch_atvVideoId(Object entry) { return entry == item ? AUDIO_ID : VIDEO_ID; }
                @Override public void patch_atvRemove(Object entry) {
                    assertSame(item, entry);
                    removed.set(removes);
                }
            };
            EnableAudioVideoSwitchPatch.capture(queue);
            VideoInformation.setVideoId(AUDIO_ID);
            assertFalse(EnableAudioVideoSwitchPatch.finishSwitch(queue, queue.executor, 0, queue.item, VIDEO_ID, true));
            VideoInformation.setVideoId(VIDEO_ID);
            assertEquals(removes, EnableAudioVideoSwitchPatch.finishSwitch(queue, queue.executor, 0, queue.item, VIDEO_ID, true));
        }
    }

    private static final class TestPill extends View {
        float alpha;

        TestPill() {
            super(new ContextWrapper(null));
        }

        @Override public void setAlpha(float alpha) { this.alpha = alpha; }
    }

    private static class TestQueue implements EnableAudioVideoSwitchPatch.QueueAccess {
        final Object item = new Object();
        final Executor executor;
        int enqueued;

        TestQueue(Executor executor) {
            this.executor = executor;
        }

        @Override public void patch_atvEnqueue(byte[] command) { enqueued++; }
        @Override public Executor patch_atvExecutor() { return executor; }
        @Override public int patch_atvCurrentIndex() { return 0; }
        @Override public Object[] patch_atvItems() { return new Object[] {item}; }
        @Override public String patch_atvVideoId(Object item) { return AUDIO_ID; }
        @Override public void patch_atvRemove(Object item) { throw new AssertionError(); }
        @Override public void patch_atvMove(int from, int to) { throw new AssertionError(); }
        @Override public Object patch_atvPrimaryLane() { return this; }
        @Override public void patch_atvAddListener(Object lane, Object listener) { throw new AssertionError(); }
        @Override public boolean patch_atvLocal() { return true; }
    }
}
