/*
 * Copyright 2026 Morphe.
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */
package app.morphe.extension.music.patches;

import java.util.List;
import app.morphe.extension.shared.Logger;

/** Observes native occurrence identity without creating an Entry or changing mappings. */
final class PlaylistEntryDiagnostics {
    static final int H3_MENU_KEY = 536_870_900;
    private static final int MAX_ROWS = 64;
    private static final int MAX_BYTES = 96 * 1024;

    static void traceH3(byte[] row, String playlist, List<Object> batch) {
        if (!Logger.isDebugEnabled()) return;
        String occurrence = new ProtoMessage(row).messagePath(12, 1).utf8Text();
        boolean valid = playlist.startsWith("PL") && PlaylistTagsProto.isPlaylistId(playlist)
                && !occurrence.trim().isEmpty() && occurrence.length() <= 256;
        int matches = 0, visited = 0, bytes = 0, unreadable = 0;
        boolean complete = valid;
        if (valid) {
            for (Object item : batch) {
                if (visited >= MAX_ROWS || bytes >= MAX_BYTES) { complete = false; break; }
                visited++;
                byte[] original = PlaylistShelfBinding.originalBytes(item);
                if (original == null) continue;
                bytes += original.length;
                if (bytes > MAX_BYTES) { complete = false; break; }
                try {
                    if (occurrence.equals(new ProtoMessage(original).messagePath(12, 1).utf8Text())) matches++;
                } catch (IllegalArgumentException ex) {
                    unreadable++;
                    complete = false;
                }
            }
        }
        boolean unique = valid && complete && matches == 1;
        String reason = !valid ? "missing-or-invalid-playlist-occurrence"
                : matches > 1 ? "duplicate-occurrence-in-batch"
                : !complete ? "incomplete-bounded-check"
                : matches == 0 ? "occurrence-not-found-in-batch" : "unique-native-row-in-current-batch";
        boolean saved = valid && ReplacementMappings.selection(OccurrenceReplacement.key(playlist, occurrence)) != null;
        boolean button = new ProtoMessage(row).messagePath(9, 66_439_850).repeatedMessageField(1).stream()
                .anyMatch(action -> !action.messagePath(66_441_155, H3_MENU_KEY).isEmpty());
        String message = "Manual replacement hypothesis: H3 sample="
                + Integer.toHexString(java.util.Arrays.hashCode(row))
                + " playlist=" + playlist + " occurrencePath=row/12/1 occurrence=" + printable(occurrence)
                + " result=" + (unique ? "row-identified" : "unresolved") + " reason=" + reason
                + " matchesInBatch=" + matches + " checkedRows=" + visited + " checkedBytes=" + bytes
                + " complete=" + complete + " unreadable=" + unreadable
                + " videoId=unresolved globalMappingReady=" + saved + " reasonMapping=local-playlist-occurrence-key"
                + " unavailable=" + (new ProtoMessage(row).varintField(20) == 2)
                + " buttonPrepared=" + button + " overflowMode=" + new ProtoMessage(row).varintField(13)
                + " primaryPopupPreserved=" + !new ProtoMessage(row).messagePath(5, 76_623_563).isEmpty()
                + " scope=current-batch-only playback=unchanged mappings=unchanged";
        Logger.printDebug(() -> message);
    }

    private static String printable(String value) {
        return value.length() > 256 ? "<oversized>" : value.replaceAll("[^A-Za-z0-9_-]", "?");
    }
}
