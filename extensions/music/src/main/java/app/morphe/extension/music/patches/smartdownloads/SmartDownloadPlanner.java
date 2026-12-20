/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.music.patches.smartdownloads;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Selects candidates for a bounded download batch without dispatching or changing download state. */
final class SmartDownloadPlanner {

    enum NativeState {
        ELIGIBLE_TO_REQUEST,
        QUEUED_OR_TRANSFERRING,
        PLAYABLE,
        UNAVAILABLE
    }

    record Candidate(String videoId, double score, long estimatedBytes) {}

    private SmartDownloadPlanner() {}

    /**
     * Inputs must belong to the same current account. Slots and bytes are the remaining budget
     * after accounting for retained downloads, pending work and reserved device space.
     * A missing native decision is treated as unavailable. Size estimates are for planning only.
     */
    static List<Candidate> plan(List<SmartDownloadTrack> history, List<String> homeVideoIds,
                                Map<String, NativeState> nativeStates, int playThreshold,
                                int availableSlots, long availableBytes, long nowMs) {
        if (availableSlots <= 0 || availableBytes <= 0) return List.of();

        Map<String, SmartDownloadTrack> known = new LinkedHashMap<>();
        for (SmartDownloadTrack track : history) {
            known.put(track.videoId, track);
        }

        List<Candidate> ranked = new ArrayList<>();
        for (SmartDownloadTrack track : known.values()) {
            if (track.playCount >= playThreshold && canPlan(track.videoId, track, nativeStates)) {
                ranked.add(candidate(track.videoId, track, nowMs));
            }
        }
        ranked.sort(Comparator.comparingDouble(Candidate::score).reversed()
                .thenComparing(Candidate::videoId));

        Set<String> seen = new HashSet<>();
        for (Candidate candidate : ranked) seen.add(candidate.videoId());
        boolean reserveHomeSlot = availableSlots > 1 && !ranked.isEmpty();
        for (String videoId : homeVideoIds) {
            SmartDownloadTrack track = known.get(videoId);
            if (!canPlan(videoId, track, nativeStates) || !seen.add(videoId)) continue;

            Candidate candidate = candidate(videoId, track, nowMs);
            if (reserveHomeSlot && (track == null || track.playCount == 0)
                    && candidate.estimatedBytes() <= availableBytes) {
                // Give one unheard Home recommendation room before filling from listening history.
                ranked.add(0, candidate);
                reserveHomeSlot = false;
            } else {
                ranked.add(candidate);
            }
        }

        List<Candidate> selected = new ArrayList<>();
        for (Candidate candidate : ranked) {
            if (selected.size() == availableSlots) break;
            if (candidate.estimatedBytes() > availableBytes) continue;
            selected.add(candidate);
            availableBytes -= candidate.estimatedBytes();
        }
        return List.copyOf(selected);
    }

    private static boolean canPlan(String videoId, SmartDownloadTrack track,
                                   Map<String, NativeState> nativeStates) {
        return !videoId.isEmpty() && nativeStates.get(videoId) == NativeState.ELIGIBLE_TO_REQUEST
                && (track == null || (!track.isExcluded && !track.isCached && !track.isDownloading));
    }

    private static Candidate candidate(String videoId, SmartDownloadTrack track, long nowMs) {
        return track == null
                ? new Candidate(videoId, 0.0, SmartDownloadTrack.DEFAULT_ESTIMATED_BYTES)
                : new Candidate(videoId, SmartScoringEngine.computeRecommendationScore(track, nowMs),
                        track.effectiveSizeBytes());
    }
}
