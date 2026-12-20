/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.music.patches.smartdownloads;

import static app.morphe.extension.music.patches.smartdownloads.SmartDownloadPlanner.NativeState.ELIGIBLE_TO_REQUEST;
import static app.morphe.extension.music.patches.smartdownloads.SmartDownloadPlanner.NativeState.PLAYABLE;
import static app.morphe.extension.music.patches.smartdownloads.SmartDownloadPlanner.NativeState.QUEUED_OR_TRANSFERRING;
import static app.morphe.extension.music.patches.smartdownloads.SmartDownloadPlanner.NativeState.UNAVAILABLE;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.Test;

public class SmartDownloadPlannerTest {

    private static final long NOW_MS = 1_700_000_000_000L;
    private static final long ESTIMATE = SmartDownloadTrack.DEFAULT_ESTIMATED_BYTES;

    @Test
    public void includesAnUnheardHomeSongAndRanksHistoryWithoutUpdatingIt() {
        var frequent = played("frequent", 8);
        var occasional = played("occasional", 3);
        var plan = SmartDownloadPlanner.plan(List.of(occasional, frequent),
                List.of("new", "frequent", "new"),
                Map.of("new", ELIGIBLE_TO_REQUEST, "frequent", ELIGIBLE_TO_REQUEST,
                        "occasional", ELIGIBLE_TO_REQUEST),
                3, 3, ESTIMATE * 3, NOW_MS);

        assertEquals(List.of("new", "frequent", "occasional"), ids(plan));
        assertTrue(plan.get(1).score() > plan.get(2).score());
        assertEquals(0.0, frequent.recommendationScore, 0.0);
        assertFalse(frequent.isDownloading);
    }

    @Test
    public void skipsUnknownUnavailableAlreadyPlayableAndPendingItems() {
        var plan = SmartDownloadPlanner.plan(List.of(),
                List.of("unknown", "denied", "manual", "pending", "new"),
                Map.of("denied", UNAVAILABLE, "manual", PLAYABLE,
                        "pending", QUEUED_OR_TRANSFERRING, "new", ELIGIBLE_TO_REQUEST),
                3, 10, ESTIMATE * 10, NOW_MS);

        assertEquals(List.of("new"), ids(plan));
    }

    @Test
    public void respectsKnownExclusionsAndDoesNotRepeatManagedDownloads() {
        var excluded = played("excluded", 10);
        excluded.isExcluded = true;
        var cached = played("cached", 10);
        cached.isCached = true;
        var pending = played("pending", 10);
        pending.isDownloading = true;
        var plan = SmartDownloadPlanner.plan(List.of(excluded, cached, pending),
                List.of("excluded", "cached", "pending"),
                Map.of("excluded", ELIGIBLE_TO_REQUEST, "cached", ELIGIBLE_TO_REQUEST,
                        "pending", ELIGIBLE_TO_REQUEST),
                3, 3, ESTIMATE * 3, NOW_MS);

        assertTrue(plan.isEmpty());
    }

    @Test
    public void skipsOversizedTracksAndKeepsWithinRemainingBudget() {
        var large = played("large", 9);
        large.sizeBytes = ESTIMATE + 1;
        var exact = played("exact", 5);
        exact.sizeBytes = ESTIMATE;
        var plan = SmartDownloadPlanner.plan(List.of(large, exact), List.of("new"),
                Map.of("large", ELIGIBLE_TO_REQUEST, "exact", ELIGIBLE_TO_REQUEST, "new", ELIGIBLE_TO_REQUEST),
                3, 1, ESTIMATE, NOW_MS);

        assertEquals(List.of("exact"), ids(plan));
        assertEquals(ESTIMATE, plan.get(0).estimatedBytes());
    }

    @Test
    public void chargesEachSelectionAgainstTheSameRemainingBudget() {
        var plan = SmartDownloadPlanner.plan(List.of(), List.of("first", "second", "third"),
                Map.of("first", ELIGIBLE_TO_REQUEST, "second", ELIGIBLE_TO_REQUEST,
                        "third", ELIGIBLE_TO_REQUEST),
                3, 3, ESTIMATE * 2, NOW_MS);

        assertEquals(List.of("first", "second"), ids(plan));
        assertEquals(ESTIMATE * 2, plan.stream()
                .mapToLong(SmartDownloadPlanner.Candidate::estimatedBytes).sum());
    }

    @Test
    public void doesNotPlanWhenReservedSlotsOrBytesAreExhausted() {
        var states = Map.of("new", ELIGIBLE_TO_REQUEST);
        assertTrue(SmartDownloadPlanner.plan(List.of(), List.of("new"), states,
                3, 0, ESTIMATE, NOW_MS).isEmpty());
        assertTrue(SmartDownloadPlanner.plan(List.of(), List.of("new"), states,
                3, 5, ESTIMATE - 1, NOW_MS).isEmpty());
    }

    private static List<String> ids(List<SmartDownloadPlanner.Candidate> plan) {
        return plan.stream().map(SmartDownloadPlanner.Candidate::videoId).toList();
    }

    private static SmartDownloadTrack played(String videoId, int plays) {
        var track = new SmartDownloadTrack(videoId);
        track.playCount = plays;
        track.lastPlayedMs = NOW_MS;
        return track;
    }
}
