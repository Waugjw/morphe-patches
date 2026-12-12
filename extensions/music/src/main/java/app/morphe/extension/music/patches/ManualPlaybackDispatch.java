package app.morphe.extension.music.patches;

import app.morphe.extension.shared.Logger;

/** Change only the media-load descriptor. Native playlist construction keeps its original command. */
public final class ManualPlaybackDispatch {
    public interface Descriptor {
        byte[] patch_manualWatchCommand();
        Object patch_manualPlayback(byte[] watch);
        default byte[] patch_manualOriginalCommand() { return patch_manualWatchCommand(); }
    }

    public static Object prepare(Object source) {
        if (!PlaylistReplacement.enabled() || !(source instanceof Descriptor descriptor)) return source;
        try {
            byte[] original = descriptor.patch_manualOriginalCommand();
            byte[] progress = descriptor.patch_manualWatchCommand();
            byte[] command = new ProtoMessage(original).messageField(48_687_757).isEmpty() ? progress : original;
            var entry = PlaylistTagsProto.menuEntry(command);
            if (entry == null || ManualSongReplacement.requestedTarget(entry.video())) return source;
            var choice = PlaylistReplacement.mappings.selection(entry);
            if (choice == null || explicitVideo(entry)) return source;
            byte[] watch = watch(choice.renderer(), progress);
            Object replacement = descriptor.patch_manualPlayback(watch);
            return replacement == null ? source : replacement;
        } catch (Exception invalid) {
            Logger.printException(() -> "Could not prepare manual playback descriptor", invalid);
            return source;
        }
    }

    private static boolean explicitVideo(PlaylistTagsProto.Entry entry) {
        var queue = EnableAudioVideoSwitchPatch.capturedQueue();
        if (queue == null || !queue.patch_atvLocal() || PlaylistReplacement.freshTap(entry)) return false;
        Object[] rows = queue.patch_atvItems();
        int index = queue.patch_atvCurrentIndex();
        return rows != null && index >= 0 && index < rows.length
                && entry.video().equals(queue.patch_atvVideoId(rows[index]))
                && ManualSongReplacement.explicitVideo(queue, rows[index]);
    }

    static byte[] watch(byte[] renderer, byte[] sourceCommand) {
        byte[] standalone = NativePlaylistReplacement.watchAt(renderer);
        byte[] target = NativePlaylistReplacement.appendBytes(new byte[0], 7,
                NativePlaylistReplacement.appendBytes(new byte[0], 48_687_757, standalone));
        byte[] source = NativePlaylistReplacement.appendBytes(new byte[0], 7, sourceCommand);
        return new ProtoMessage(NativePlaylistReplacement.resumeAt(target, new ProtoMessage(source)))
                .messagePath(7, 48_687_757).serializedBytes();
    }
}
