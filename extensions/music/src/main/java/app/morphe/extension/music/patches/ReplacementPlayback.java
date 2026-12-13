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
    }

    private static final int WATCH = 48_687_757;
    private static final int POSITION = 7;

    // Patched off on native layouts whose early request boundary has not been verified.
    static boolean supported() { return true; }

    public static Object prepare(Object source) {
        if (!ManualSongReplacementPatch.enabled() || !(source instanceof Descriptor descriptor)) return source;
        try {
            byte[] original = descriptor.patch_manualOriginalCommand();
            byte[] progress = descriptor.patch_manualWatchCommand();
            byte[] command = new ProtoMessage(original).messageField(WATCH).isEmpty() ? progress : original;
            var entry = PlaylistTagsProto.menuEntry(command);
            if (entry == null || ManualSongReplacement.isRequestedTarget(entry.video())) return source;
            var selection = ReplacementMappings.selection(entry.video());
            if (selection == null) return source;
            // Native local data can already play B while its original command still
            // names playlist occurrence A. Do not dispatch a second transaction.
            if (selection.target().equals(new ProtoMessage(progress).messageField(WATCH).stringField(1))) return source;
            var queue = EnableAudioVideoSwitchPatch.capturedQueue();
            if (queue != null && queue.patch_atvLocal() && !ManualSongReplacementPatch.freshTap(entry)) {
                Object[] rows = queue.patch_atvItems();
                int current = queue.patch_atvCurrentIndex();
                if (rows != null && current >= 0 && current < rows.length
                        && entry.video().equals(queue.patch_atvVideoId(rows[current]))
                        && ManualSongReplacement.explicitVideo(queue, rows[current])) return source;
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
            return descriptor.patch_manualPlayback(watch);
        } catch (Exception ex) {
            Logger.printException(() -> "Replacement media request failure", ex);
            return source;
        }
    }
}
