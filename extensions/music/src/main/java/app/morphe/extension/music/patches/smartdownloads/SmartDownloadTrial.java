/*
 * Copyright 2026 Morphe.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.music.patches.smartdownloads;

import java.util.function.BiPredicate;

import app.morphe.extension.music.patches.smartdownloads.SmartDownloadPlanner.Candidate;
import app.morphe.extension.music.patches.smartdownloads.SmartDownloadPlanner.NativeState;

/**
 * Tracks a single experimental request. Run all calls on the same executor. The caller must
 * supply opaque native session handles, invalidated on every account change. The trial never
 * makes room by removing downloads and never retries.
 */
final class SmartDownloadTrial {
    enum State {
        PENDING, SCHEDULED, ACCEPTED, REFUSED, TRANSFERRING, PLAYABLE, SKIPPED, UNVERIFIED
    }

    enum NativeUpdate {
        ACCEPTED, REFUSED, TRANSFERRING, PLAYABLE, UNKNOWN
    }

    private final Candidate candidate;
    private final Object session;
    private State state = State.PENDING;

    SmartDownloadTrial(Candidate candidate, Object session) {
        this.candidate = candidate;
        this.session = session;
    }

    /**
     * Rechecks capacity and native eligibility immediately before scheduling. The caller must
     * already have applied the network and battery constraints. Scheduling must use only the
     * native request for this candidate and session, preserving the app's decision on entitlement.
     */
    State schedule(Object activeSession, NativeState eligibility, int freeSlots, long freeBytes,
                   BiPredicate<String, Object> scheduleNativeRequest) {
        if (state != State.PENDING) return state;
        if (session == null || activeSession != session) {
            return state = State.UNVERIFIED;
        }
        if (eligibility != NativeState.ELIGIBLE_TO_REQUEST || freeSlots <= 0
                || candidate.estimatedBytes() <= 0 || candidate.estimatedBytes() > freeBytes) {
            return state = State.SKIPPED;
        }
        state = State.SCHEDULED;
        try {
            if (!scheduleNativeRequest.test(candidate.videoId(), session) && state == State.SCHEDULED) {
                state = State.SKIPPED;
            }
        } catch (RuntimeException exception) {
            state = State.UNVERIFIED;
            throw exception;
        }
        return state;
    }

    /**
     * Report an update for this request, with the session actually used for the result and
     * the current active session. A native PLAYABLE result is separate from an observation
     * of playback without a network.
     */
    State onNativeUpdate(String videoId, Object resultSession, Object activeSession,
                         NativeUpdate update) {
        onAccountChanged(activeSession);
        if (!awaitsResult() || !candidate.videoId().equals(videoId)) return state;
        if (resultSession != session) return state = State.UNVERIFIED;
        state = switch (update) {
            case ACCEPTED -> state == State.SCHEDULED ? State.ACCEPTED : state;
            case REFUSED -> State.REFUSED;
            case TRANSFERRING -> state == State.ACCEPTED ? State.TRANSFERRING : state;
            case PLAYABLE -> state == State.SCHEDULED ? state : State.PLAYABLE;
            case UNKNOWN -> State.UNVERIFIED;
        };
        return state;
    }

    State onAccountChanged(Object activeSession) {
        if ((state == State.PENDING || awaitsResult()) && activeSession != session) {
            state = State.UNVERIFIED;
        }
        return state;
    }

    private boolean awaitsResult() {
        return state == State.SCHEDULED || state == State.ACCEPTED || state == State.TRANSFERRING;
    }
}
