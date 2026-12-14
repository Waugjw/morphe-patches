/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6279
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import app.morphe.extension.shared.Logger;

/** Prepares only the media request; native playlist commands keep their source identity. */
public final class ReplacementPlayback {
    public interface Descriptor {
        byte[] patch_manualOriginalCommand();
        byte[] patch_manualWatchCommand();
        Object patch_manualPlayback(byte[] watch);
        Object patch_manualQueueOrigin();
        void patch_manualSetQueueOrigin(Object source, byte[] command);
        Object patch_manualPlaylistOrigin(byte[] watch);
    }

    private static final class Trace {
        final PlaylistTagsProto.Entry source;
        final String target;
        final java.util.concurrent.atomic.AtomicBoolean stopped = new java.util.concurrent.atomic.AtomicBoolean();
        Trace(PlaylistTagsProto.Entry source, String target) { this.source = source; this.target = target; }
    }
    private static volatile Trace trace;

    static boolean needsStopTrace() {
        Trace selected = trace;
        return selected != null && ManualSongReplacementPatch.enabled() && !selected.stopped.get() && Logger.isDebugEnabled()
                && selected.target.equals(app.morphe.extension.music.shared.VideoInformation.getVideoId());
    }

    /** One concise native caller/queue snapshot after a mapped H3 player is READY. */
    static void traceStop(boolean crossfade, int state, boolean monitorAdvanced, boolean internalNext) {
        Trace selected = trace;
        if (selected == null || state != 3 || !needsStopTrace() || !selected.stopped.compareAndSet(false, true)) return;
        Logger.printDebug(() -> {
            String queueState = "absent";
            try {
                var queue = EnableAudioVideoSwitchPatch.capturedQueue();
                if (queue != null) {
                    // This callback can run on the main thread. Read the native index,
                    // never snapshot a lane here: its subList can wait on the queue lock.
                    queueState = "index=" + queue.patch_atvCurrentIndex();
                }
            } catch (Exception ex) { queueState = "unreadable:" + ex.getClass().getSimpleName(); }
            StringBuilder callers = new StringBuilder();
            for (StackTraceElement frame : Thread.currentThread().getStackTrace()) {
                String name = frame.getClassName();
                if (name.equals("java.lang.Thread") || name.startsWith("app.morphe.")) continue;
                if (callers.length() != 0) callers.append(" > ");
                callers.append(name).append('.').append(frame.getMethodName());
                if (callers.length() > 320) break;
            }
            return "Manual replacement ready-stop: source=" + selected.source + " target=" + selected.target
                    + " crossfade=" + crossfade + " monitorAdvanced=" + monitorAdvanced
                    + " internalNext=" + internalNext + " queue={" + queueState + "} callers=" + callers;
        });
    }

    private static final int WATCH = 48_687_757;
    private static final int POSITION = 7;

    // Patched off on native layouts whose early request boundary has not been verified.
    static boolean supported() { return true; }

    /** WatchNext must build the source playlist, not a radio mix for standalone media B. */
    public static Object queueOrigin(Object media) {
        if (!(media instanceof Descriptor descriptor)) return media;
        Object origin = descriptor.patch_manualQueueOrigin();
        if (origin != media) return origin;
        if (!ManualSongReplacementPatch.enabled()) return media;
        try {
            // Native copies may retain the original command without our transient field.
            // Rebuild only a proven A -> B request, never infer A from a target ID.
            byte[] command = descriptor.patch_manualOriginalCommand();
            var scoped = OccurrenceReplacement.commandSource(command);
            if (scoped != null) return descriptor.patch_manualPlaylistOrigin(OccurrenceReplacement.playlistWatch(scoped));
            var entry = PlaylistTagsProto.menuEntry(command);
            var selection = entry == null ? null : ReplacementMappings.selection(entry);
            if (selection != null && selection.target().equals(
                    new ProtoMessage(descriptor.patch_manualWatchCommand()).messageField(WATCH).stringField(1))) {
                return descriptor.patch_manualPlayback(new ProtoMessage(command).messageField(WATCH).serializedBytes());
            }
        } catch (Exception ex) {
            Logger.printException(() -> "Replacement queue origin failure", ex);
        }
        return media;
    }

    public static Object prepare(Object source) {
        if (!ManualSongReplacementPatch.enabled() || !(source instanceof Descriptor descriptor)) return source;
        try {
            byte[] original = descriptor.patch_manualOriginalCommand();
            byte[] progress = descriptor.patch_manualWatchCommand();
            byte[] command = new ProtoMessage(original).messageField(WATCH).isEmpty() ? progress : original;
            var scoped = OccurrenceReplacement.commandSource(original);
            var entry = scoped == null ? PlaylistTagsProto.menuEntry(command) : scoped;
            if (entry == null) {
                if (Logger.isDebugEnabled() && !ReplacementMappings.isEmpty()) {
                    Logger.printDebug(() -> "Manual replacement playback: result=no-playlist-entry originId="
                            + new ProtoMessage(original).messageField(WATCH).stringField(1)
                            + " mediaId=" + new ProtoMessage(progress).messageField(WATCH).stringField(1));
                }
                return source;
            }
            if (!ReplacementMappings.scoped(entry) && ManualSongReplacement.isRequestedTarget(entry.video())) return source;
            var selection = ReplacementMappings.selection(entry);
            if (selection == null) return scoped == null ? source
                    : descriptor.patch_manualPlaylistOrigin(OccurrenceReplacement.playlistWatch(scoped));
            // Native local data can already play B while its original command still
            // names playlist occurrence A. Do not dispatch a second transaction.
            if (selection.target().equals(new ProtoMessage(progress).messageField(WATCH).stringField(1))
                    && (scoped == null || descriptor.patch_manualQueueOrigin() != source)) {
                Logger.printDebug(() -> "Manual replacement playback: entry=" + entry + " target=" + selection.target()
                        + " result=already-prepared");
                return source;
            }
            var queue = EnableAudioVideoSwitchPatch.capturedQueue();
            if (scoped == null && queue != null && queue.patch_atvLocal() && !ManualSongReplacementPatch.freshTap(entry)) {
                Object[] rows = queue.patch_atvItems();
                int current = queue.patch_atvCurrentIndex();
                if (rows != null && current >= 0 && current < rows.length
                        && entry.video().equals(queue.patch_atvVideoId(rows[current]))
                        && ManualSongReplacement.explicitVideo(queue, rows[current])) {
                    Logger.printDebug(() -> "Manual replacement playback: entry=" + entry + " result=explicit-video");
                    return source;
                }
            }
            byte[] watch = PlaylistTrackTapPatch.replacementWatchEndpoint(selection.renderer());
            // Keep the native float resume position, never the source playlist/occurrence.
            byte[] position = new ProtoMessage(progress).messageField(WATCH).serializedBytes();
            var input = com.google.protobuf.CodedInputStream.newInstance(position);
            while (!input.isAtEnd()) {
                int tag = input.readTag();
                if (tag == (POSITION << 3 | 5)) {
                    var bytes = new java.io.ByteArrayOutputStream();
                    var output = com.google.protobuf.CodedOutputStream.newInstance(bytes);
                    output.writeFloat(POSITION, input.readFloat());
                    output.flush();
                    var combined = new java.io.ByteArrayOutputStream();
                    combined.write(watch); combined.write(bytes.toByteArray());
                    watch = combined.toByteArray();
                    break;
                }
                if (!input.skipField(tag)) break;
            }
            Object prepared = descriptor.patch_manualPlayback(watch);
            if (scoped != null) {
                // Session consumers identify the media through its original command too.
                // Keep B's real command there; only Next reads the separate playlist source.
                ((Descriptor) prepared).patch_manualSetQueueOrigin(
                        descriptor.patch_manualPlaylistOrigin(OccurrenceReplacement.playlistWatch(scoped)),
                        OccurrenceReplacement.navigation(selection.renderer(), scoped));
            }
            if (scoped != null && Logger.isDebugEnabled()) trace = new Trace(scoped, selection.target());
            Logger.printDebug(() -> "Manual replacement playback: entry=" + entry + " target=" + selection.target()
                    + " result=prepared mediaCommand=" + (prepared instanceof Descriptor actual
                    ? new ProtoMessage(actual.patch_manualWatchCommand()).messageField(WATCH).stringField(1) : "absent")
                    + " occurrenceSource=" + (scoped != null)
                    + " originPreserved=" + (prepared instanceof Descriptor actual
                    && (scoped == null ? java.util.Arrays.equals(original, actual.patch_manualOriginalCommand())
                    : scoped.equals(OccurrenceReplacement.commandSource(actual.patch_manualOriginalCommand())))));
            return prepared;
        } catch (Exception ex) {
            Logger.printException(() -> "Replacement media request failure", ex);
            return source;
        }
    }
}
