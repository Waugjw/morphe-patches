/*
 * Copyright 2026 Morphe.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.music.patches.smartdownloads;

import static org.junit.Assert.assertEquals;

import java.util.concurrent.atomic.AtomicInteger;

import org.junit.Test;

import app.morphe.extension.music.patches.smartdownloads.SmartDownloadPlanner.Candidate;
import app.morphe.extension.music.patches.smartdownloads.SmartDownloadPlanner.NativeState;
import app.morphe.extension.music.patches.smartdownloads.SmartDownloadTrial.NativeUpdate;
import app.morphe.extension.music.patches.smartdownloads.SmartDownloadTrial.State;

public class SmartDownloadTrialTest {
    private static final String SONG = "abcdefghijk";
    private static final long SIZE = 1024;
    private final Object account = new Object();
    private final Candidate candidate = new Candidate(SONG, 0, SIZE);

    @Test
    public void skipsWhenBytesOrSlotsRunOutWithoutScheduling() {
        var noBytes = new SmartDownloadTrial(candidate, account);
        var noSlots = new SmartDownloadTrial(candidate, account);
        assertEquals(State.SKIPPED, noBytes.schedule(account, NativeState.ELIGIBLE_TO_REQUEST,
                1, SIZE - 1, (id, session) -> unexpectedRequest()));
        assertEquals(State.SKIPPED, noSlots.schedule(account, NativeState.ELIGIBLE_TO_REQUEST,
                0, SIZE, (id, session) -> unexpectedRequest()));
    }

    @Test
    public void rejectsUnknownEligibilityOrExistingTransfer() {
        for (NativeState status : new NativeState[]{null, NativeState.UNAVAILABLE,
                NativeState.QUEUED_OR_TRANSFERRING, NativeState.PLAYABLE}) {
            var trial = new SmartDownloadTrial(candidate, account);
            assertEquals(State.SKIPPED, trial.schedule(account, status, 1, SIZE,
                    (id, session) -> unexpectedRequest()));
        }
    }

    @Test
    public void refusesToScheduleForAChangedAccount() {
        var trial = new SmartDownloadTrial(candidate, account);
        assertEquals(State.UNVERIFIED, trial.schedule(new Object(), NativeState.ELIGIBLE_TO_REQUEST,
                1, SIZE, (id, session) -> unexpectedRequest()));
    }

    @Test
    public void accountSwitchDropsLateCompletionAndPreventsRetry() {
        var trial = new SmartDownloadTrial(candidate, account);
        assertEquals(State.SCHEDULED, schedule(trial));
        assertEquals(State.UNVERIFIED, trial.onAccountChanged(new Object()));
        assertEquals(State.UNVERIFIED, trial.onNativeUpdate(SONG, account, account, NativeUpdate.PLAYABLE));
        assertEquals(State.UNVERIFIED, trial.schedule(account, NativeState.ELIGIBLE_TO_REQUEST,
                1, SIZE, (id, session) -> unexpectedRequest()));
    }

    @Test
    public void completionWithoutNativeAccountProofStaysUnverified() {
        var trial = new SmartDownloadTrial(candidate, account);
        assertEquals(State.SCHEDULED, schedule(trial));
        assertEquals(State.UNVERIFIED, trial.onNativeUpdate(SONG, null, account, NativeUpdate.PLAYABLE));
    }

    @Test
    public void distinguishesSchedulingAcceptanceTransferAndPlaybackForOneSong() {
        var trial = new SmartDownloadTrial(candidate, account);
        var calls = new AtomicInteger();
        assertEquals(State.SCHEDULED, trial.schedule(account, NativeState.ELIGIBLE_TO_REQUEST,
                1, SIZE, (id, session) -> {
                    assertEquals(SONG, id);
                    assertEquals(account, session);
                    return calls.incrementAndGet() == 1;
                }));
        assertEquals(State.SCHEDULED, trial.schedule(account, NativeState.ELIGIBLE_TO_REQUEST,
                1, SIZE, (id, session) -> unexpectedRequest()));
        assertEquals(State.SCHEDULED, trial.onNativeUpdate("anotherSong", account, account, NativeUpdate.PLAYABLE));
        assertEquals(State.SCHEDULED, trial.onNativeUpdate(SONG, account, account, NativeUpdate.PLAYABLE));
        assertEquals(State.ACCEPTED, trial.onNativeUpdate(SONG, account, account, NativeUpdate.ACCEPTED));
        assertEquals(State.TRANSFERRING, trial.onNativeUpdate(SONG, account, account, NativeUpdate.TRANSFERRING));
        assertEquals(State.PLAYABLE, trial.onNativeUpdate(SONG, account, account, NativeUpdate.PLAYABLE));
        assertEquals(1, calls.get());
    }

    @Test
    public void nativeRefusalIsTerminal() {
        var trial = new SmartDownloadTrial(candidate, account);
        assertEquals(State.SCHEDULED, schedule(trial));
        assertEquals(State.REFUSED, trial.onNativeUpdate(SONG, account, account, NativeUpdate.REFUSED));
        assertEquals(State.REFUSED, trial.onNativeUpdate(SONG, account, account, NativeUpdate.PLAYABLE));
    }

    private State schedule(SmartDownloadTrial trial) {
        return trial.schedule(account, NativeState.ELIGIBLE_TO_REQUEST, 1, SIZE, (id, session) -> true);
    }

    private static boolean unexpectedRequest() {
        throw new AssertionError("Scheduled an unexpected native request");
    }
}
