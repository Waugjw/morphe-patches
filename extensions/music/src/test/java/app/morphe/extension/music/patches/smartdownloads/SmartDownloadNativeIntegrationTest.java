/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.music.patches.smartdownloads;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.Test;

/**
 * Exercises the real planner against a simulated native boundary. The fixture never invokes a
 * resolver, constructs an offline command, or contacts YouTube Music.
 */
public class SmartDownloadNativeIntegrationTest {
    private static final String VIDEO_ID = "abcdefghijk";
    private static final long BUDGET_BYTES = SmartDownloadTrack.DEFAULT_ESTIMATED_BYTES;

    @Test
    public void requiresPlayableAndOfflinePlaybackAfterAcceptingOnePlannedRequest() {
        var scenario = new Scenario();
        var planned = scenario.planOne();

        assertEquals(VIDEO_ID, planned.candidate().videoId());
        assertEquals(RequestResult.ACCEPTED, scenario.submit(planned));
        assertEquals(1, scenario.nativeApp.requestCount);
        assertFalse(scenario.isConfirmed(planned));
        assertFalse(scenario.canPlanAnotherRequest());
        assertEquals(RequestResult.NO_REQUEST_NEEDED, scenario.submit(planned));
        assertEquals(1, scenario.nativeApp.requestCount);

        scenario.nativeApp.offlinePlaybackObserved = true;
        assertFalse(scenario.isConfirmed(planned));
        scenario.nativeApp.offlinePlaybackObserved = false;
        scenario.nativeApp.state = SmartDownloadPlanner.NativeState.PLAYABLE;
        assertFalse(scenario.isConfirmed(planned));
        scenario.nativeApp.offlinePlaybackObserved = true;
        assertTrue(scenario.isConfirmed(planned));
        assertFalse(scenario.canPlanAnotherRequest());
    }

    @Test
    public void preservesTheNativeRefusalEvenAfterPlanningFoundAnEligibleTrack() {
        var scenario = new Scenario();
        var planned = scenario.planOne();
        scenario.nativeApp.result = RequestResult.REFUSED_BY_APP;

        assertEquals(RequestResult.REFUSED_BY_APP, scenario.submit(planned));
        assertEquals(1, scenario.nativeApp.requestCount);
        assertFalse(scenario.isConfirmed(planned));
        assertFalse(scenario.canPlanAnotherRequest());
    }

    @Test
    public void neverDispatchesCandidateFromAnOldAccountSession() {
        var scenario = new Scenario();
        var planned = scenario.planOne();
        scenario.nativeApp.session = new Object();

        assertEquals(RequestResult.STALE_SESSION, scenario.submit(planned));
        assertEquals(0, scenario.nativeApp.requestCount);
    }

    @Test
    public void neverConfirmsLatePlaybackFromAnOldAccountSession() {
        var scenario = new Scenario();
        var planned = scenario.planOne();
        assertEquals(RequestResult.ACCEPTED, scenario.submit(planned));
        scenario.nativeApp.state = SmartDownloadPlanner.NativeState.PLAYABLE;
        scenario.nativeApp.offlinePlaybackObserved = true;
        scenario.nativeApp.session = new Object();

        assertFalse(scenario.isConfirmed(planned));
    }

    @Test
    public void doesNotDispatchIfTheAppHasQueuedAManualDownloadSincePlanning() {
        var scenario = new Scenario();
        var planned = scenario.planOne();
        scenario.nativeApp.state = SmartDownloadPlanner.NativeState.QUEUED_OR_TRANSFERRING;

        assertEquals(RequestResult.NO_REQUEST_NEEDED, scenario.submit(planned));
        assertEquals(0, scenario.nativeApp.requestCount);
        assertFalse(scenario.isConfirmed(planned));
    }

    private enum RequestResult {
        ACCEPTED, REFUSED_BY_APP, STALE_SESSION, NO_REQUEST_NEEDED
    }

    private record PlannedRequest(Object session, SmartDownloadPlanner.Candidate candidate) {}

    private static final class Scenario {
        final SimulatedNativeApp nativeApp = new SimulatedNativeApp();
        private PlannedRequest accepted;

        PlannedRequest planOne() {
            return new PlannedRequest(nativeApp.session, plan().get(0));
        }

        boolean canPlanAnotherRequest() {
            return !plan().isEmpty();
        }

        private List<SmartDownloadPlanner.Candidate> plan() {
            return SmartDownloadPlanner.plan(List.of(), List.of(VIDEO_ID),
                    Map.of(VIDEO_ID, nativeApp.state), 3, 1, BUDGET_BYTES, 0);
        }

        RequestResult submit(PlannedRequest request) {
            RequestResult result = nativeApp.request(request.session(), request.candidate().videoId());
            if (result == RequestResult.ACCEPTED) accepted = request;
            return result;
        }

        boolean isConfirmed(PlannedRequest request) {
            return request.equals(accepted) && request.session() == nativeApp.session
                    && nativeApp.state == SmartDownloadPlanner.NativeState.PLAYABLE
                    && nativeApp.offlinePlaybackObserved;
        }
    }

    private static final class SimulatedNativeApp {
        Object session = new Object();
        SmartDownloadPlanner.NativeState state = SmartDownloadPlanner.NativeState.ELIGIBLE_TO_REQUEST;
        RequestResult result = RequestResult.ACCEPTED;
        boolean offlinePlaybackObserved;
        int requestCount;

        RequestResult request(Object plannedSession, String videoId) {
            if (plannedSession != session) return RequestResult.STALE_SESSION;
            assertEquals(VIDEO_ID, videoId);
            if (state != SmartDownloadPlanner.NativeState.ELIGIBLE_TO_REQUEST) {
                return RequestResult.NO_REQUEST_NEEDED;
            }
            requestCount++;
            state = result == RequestResult.ACCEPTED
                    ? SmartDownloadPlanner.NativeState.QUEUED_OR_TRANSFERRING
                    : SmartDownloadPlanner.NativeState.UNAVAILABLE;
            return result;
        }
    }
}
