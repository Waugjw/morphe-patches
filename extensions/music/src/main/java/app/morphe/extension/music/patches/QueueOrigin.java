/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6279
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import static app.morphe.extension.music.patches.PlaylistDisplay.append;
import static app.morphe.extension.music.patches.PlaylistDisplay.utf8;
import static app.morphe.extension.music.patches.PlaylistDisplay.without;

import androidx.annotation.Nullable;

import app.morphe.extension.music.patches.PlaylistTagsProto.Entry;
import app.morphe.extension.music.patches.ReplacementMappings.Selection;
import app.morphe.extension.shared.Logger;

/**
 * Plays the replacement of a queue item, and keeps the source track with the item.
 * The source is saved in the item payload, so it survives the app saving and restoring the queue.
 */
public final class QueueOrigin {
    /**
     * Payload of a queue item.
     */
    public interface Payload {
        Object patch_parseQueuePayload(byte[] bytes);

        @Nullable
        Object patch_queueOriginState();

        void patch_queueOriginState(@Nullable Object state);
    }

    /**
     * Not a field of the app. Holds the original payload, the target and if the video version was chosen.
     */
    private static final int ORIGIN = 500_000_044;
    private static final int ORIGIN_PAYLOAD = 1;
    private static final int ORIGIN_TARGET = 2;
    private static final int ORIGIN_VIDEO = 3;
    private static final String ORIGIN_VIDEO_VALUE = "v";
    private static final int MAX_PAYLOAD_BYTES = 64 * 1024;

    // A payload is a renderer, or a wrapper with the renderer in field 1 > 51779701.
    private static final int RENDERER_VIDEO_ID = 10;
    private static final int RENDERER_NAVIGATION = 7;
    // Native queue items read this when an unavailable row has no Watch descriptor.
    private static final int RENDERER_OCCURRENCE = 26;
    private static final int WATCH_ENDPOINT = 48_687_757;
    private static final int WRAPPER_RENDERER = 1;
    private static final int WRAPPER_FIELD_2 = 2;
    private static final int WRAPPED_RENDERER = 51_779_701;

    /**
     * @param video If the user switched to the source video with the audio/video switch.
     */
    record Source(byte[] original, Entry entry, String target, boolean video, boolean playlistCommand) {
    }

    /**
     * Cached state of a payload without a source.
     */
    private static final Object NO_SOURCE = new Object();

    /** A native protobuf is immutable; repeat hooks need no work until mappings change. */
    private record Prepared(Source source, long version) {}

    private QueueOrigin() {
    }

    static ProtoMessage renderer(byte[] payload) {
        var root = new ProtoMessage(payload);
        var wrapped = root.messagePath(WRAPPER_RENDERER, WRAPPED_RENDERER);
        return wrapped.isEmpty() ? root : wrapped;
    }

    @Nullable
    static Entry entry(byte[] payload) {
        var row = renderer(payload);
        var navigation = row.messageField(RENDERER_NAVIGATION);
        Entry scoped = OccurrenceReplacement.commandSource(navigation.serializedBytes());
        if (scoped != null) return scoped;
        Entry entry = PlaylistTagsProto.entry(navigation.serializedBytes());
        if (entry != null || !ReplacementPlayback.supported()) return entry;
        String endpoint = navigation.messageField(WATCH_ENDPOINT).stringField(1);
        Entry pending = endpoint.isEmpty()
                ? ManualSongReplacementPatch.pendingOccurrence(row.stringField(RENDERER_OCCURRENCE)) : null;
        if (pending != null) return pending;
        String video = row.stringField(RENDERER_VIDEO_ID);
        return ReplacementMappings.isVideoId(video) && (endpoint.isEmpty() || endpoint.equals(video))
                ? new Entry("", "", video) : null;
    }

    @Nullable
    private static Source source(@Nullable byte[] payload) {
        if (payload == null) return null;
        try {
            var marker = new ProtoMessage(payload).messageField(ORIGIN);
            if (marker.isEmpty()) return null;
            byte[] original = marker.messageField(ORIGIN_PAYLOAD).serializedBytes();
            if (original.length == 0 || original.length > MAX_PAYLOAD_BYTES) return null;
            Entry entry = entry(original);
            Entry markedSource = OccurrenceReplacement.commandSource(renderer(payload)
                    .messageField(RENDERER_NAVIGATION).serializedBytes());
            if (markedSource != null && renderer(original).messagePath(RENDERER_NAVIGATION, WATCH_ENDPOINT)
                    .stringField(2).isEmpty()
                    && markedSource.occurrence().equals(renderer(original).stringField(RENDERER_OCCURRENCE))) {
                // The stored local provenance supplies the playlist after process death;
                // the original native placeholder independently confirms its occurrence.
                entry = markedSource;
            }
            String target = marker.stringField(ORIGIN_TARGET);
            if (entry == null || !ReplacementMappings.isVideoId(target) || entry.video().equals(target)) return null;

            boolean video = ORIGIN_VIDEO_VALUE.equals(marker.stringField(ORIGIN_VIDEO));
            String current = renderer(payload).stringField(RENDERER_VIDEO_ID);
            if (!current.equals(target) && !(video && current.equals(entry.video()))) return null;
            boolean scopedCommand = markedSource != null && markedSource.playlist().equals(entry.playlist())
                    && markedSource.occurrence().equals(entry.occurrence());
            if (scopedCommand) entry = markedSource;
            boolean playlistCommand = scopedCommand || java.util.Arrays.equals(
                    renderer(original).messageField(RENDERER_NAVIGATION).serializedBytes(),
                    renderer(payload).messageField(RENDERER_NAVIGATION).serializedBytes());
            return new Source(original, entry, target, video, playlistCommand);
        } catch (IllegalArgumentException ex) {
            Logger.printException(() -> "Invalid queue origin", ex);
            return null;
        }
    }

    /**
     * @return The payload with the source saved in it.
     */
    static byte[] mark(byte[] payload, byte[] original, String target, boolean video) {
        Entry entry = entry(original);
        if (ReplacementPlayback.supported() && entry != null && !entry.playlist().isEmpty()) {
            // Keep the source command locally: early media preparation loads B,
            // while Next builds A's playlist/occurrence. Never send B + A's endpoint.
            byte[] navigation = ReplacementMappings.scoped(entry)
                    ? OccurrenceReplacement.navigation(renderer(payload).serializedBytes(), entry)
                    : renderer(original).messageField(RENDERER_NAVIGATION).serializedBytes();
            byte[] row = append(without(renderer(payload).serializedBytes(), RENDERER_NAVIGATION),
                    RENDERER_NAVIGATION, navigation);
            payload = new ProtoMessage(payload).stringField(RENDERER_VIDEO_ID).isEmpty()
                    ? append(without(payload, WRAPPER_RENDERER), WRAPPER_RENDERER,
                            append(without(new ProtoMessage(payload).messageField(WRAPPER_RENDERER).serializedBytes(),
                                    WRAPPED_RENDERER), WRAPPED_RENDERER, row)) : row;
        }
        byte[] marker = append(new byte[0], ORIGIN_PAYLOAD, without(original, ORIGIN));
        marker = append(marker, ORIGIN_TARGET, utf8(target));
        if (video) marker = append(marker, ORIGIN_VIDEO, utf8(ORIGIN_VIDEO_VALUE));
        return append(without(payload, ORIGIN), ORIGIN, marker);
    }

    @Nullable
    static byte[] payload(Object row) {
        return row instanceof ManualSongReplacementPatch.Row nativeRow
                ? PlaylistTagsPatch.serialize(nativeRow.patch_playlistPayload())
                : null;
    }

    /**
     * @return The source of a queue item that plays a replacement, or null if it plays its own track.
     */
    @Nullable
    static Source source(Object row) {
        if (!(row instanceof ManualSongReplacementPatch.Row nativeRow)) return null;
        Object payload = nativeRow.patch_playlistPayload();
        if (!(payload instanceof Payload cache)) return source(PlaylistTagsPatch.serialize(payload));

        Object state = cache.patch_queueOriginState();
        if (state instanceof Source known) return known;
        if (state instanceof Prepared prepared) return prepared.source;
        if (state == NO_SOURCE) return null;
        Source decoded = source(PlaylistTagsPatch.serialize(payload));
        cache.patch_queueOriginState(decoded == null ? NO_SOURCE : decoded);
        return decoded;
    }

    private static boolean needsTapContext(byte[] payload) {
        var row = renderer(payload);
        return row.messagePath(RENDERER_NAVIGATION, WATCH_ENDPOINT).stringField(1).isEmpty()
                && !row.stringField(RENDERER_OCCURRENCE).isEmpty();
    }

    /**
     * Injection point.
     * Called before a queue item uses its payload, also when the app restores a saved queue.
     *
     * @return The payload to use.
     */
    public static Object prepare(Object payload) {
        if (!(payload instanceof Payload parser)) return payload;
        try {
            Object state = parser.patch_queueOriginState();
            boolean enabled = ManualSongReplacementPatch.enabled();
            long version = ReplacementMappings.version;
            if (state instanceof Prepared prepared && (enabled ? prepared.version == version
                    : prepared.source == null)) return payload;
            if (!enabled && state == NO_SOURCE) return payload;
            var queue = EnableAudioVideoSwitchPatch.capturedQueue();
            if (queue != null && !queue.patch_atvLocal()) return payload;

            Source saved = state instanceof Source known ? known
                    : state instanceof Prepared prepared ? prepared.source : null;
            byte[] bytes = saved == null ? PlaylistTagsPatch.serialize(payload) : null;
            if (saved == null && bytes == null) return payload;
            if (state == null) {
                saved = source(bytes);
                parser.patch_queueOriginState(saved == null ? NO_SOURCE : saved);
            }
            byte[] original = saved == null ? bytes : saved.original;
            if (original.length > MAX_PAYLOAD_BYTES) return payload;

            Entry entry = saved == null ? entry(original) : saved.entry;
            if (entry == null) {
                // A native placeholder can become identifiable when its exact tap arrives.
                if (!needsTapContext(original)) {
                    parser.patch_queueOriginState(new Prepared(null, version));
                }
                return payload;
            }
            Selection selection = enabled
                    ? ReplacementMappings.selection(entry)
                    : null;

            if (selection == null) {
                // Restore the source of a replacement that was removed.
                if (saved != null) return parser.patch_parseQueuePayload(original);
                if (!entry.playlist().isEmpty() || !needsTapContext(original)) {
                    parser.patch_queueOriginState(new Prepared(null, version));
                }
                return payload;
            }
            if (saved != null && saved.target.equals(selection.target())) {
                if (!ReplacementPlayback.supported() || saved.entry.playlist().isEmpty() || saved.playlistCommand) {
                    parser.patch_queueOriginState(new Prepared(saved, version));
                    return payload;
                }
                return parser.patch_parseQueuePayload(mark(PlaylistTagsPatch.serialize(payload),
                        original, saved.target, saved.video));
            }
            if (saved != null && saved.video) {
                return parser.patch_parseQueuePayload(
                        mark(PlaylistTagsPatch.serialize(payload), original, selection.target(), true));
            }
            // An item the replacement just enqueued gets its source from the replacement itself.
            if (!ReplacementMappings.scoped(entry)
                    && ManualSongReplacement.isRequestedTarget(renderer(original).stringField(RENDERER_VIDEO_ID))) {
                return payload;
            }

            boolean wrapped = !new ProtoMessage(original).messagePath(WRAPPER_RENDERER, WRAPPED_RENDERER).isEmpty();
            byte[] replaced = wrapped
                    ? append(without(original, WRAPPER_RENDERER, WRAPPER_FIELD_2, ORIGIN), WRAPPER_RENDERER,
                            append(new byte[0], WRAPPED_RENDERER, selection.renderer()))
                    : selection.renderer();
            return parser.patch_parseQueuePayload(mark(replaced, original, selection.target(), false));
        } catch (Exception ex) {
            Logger.printException(() -> "prepare failure", ex);
            return payload;
        }
    }
}
