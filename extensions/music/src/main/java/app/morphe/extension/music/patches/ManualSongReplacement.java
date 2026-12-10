package app.morphe.extension.music.patches;

import android.content.Context;
import java.lang.ref.WeakReference;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.IdentityHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.Callable;
import java.util.function.BooleanSupplier;
import app.morphe.extension.music.patches.EnableAudioVideoSwitchPatch.QueueAccess;
import app.morphe.extension.music.patches.jam.QueueCommand;
import app.morphe.extension.music.shared.VideoInformation;
import app.morphe.extension.music.settings.Settings;

import static app.morphe.extension.music.patches.EnableAudioVideoSwitchPatch.*;

final class ManualSongReplacement {
    // Writers hold queueEditLock; native/main-thread readers must never wait on a lock
    // held across queue executor work or player callbacks. Choices are few and written only
    // after a confirmed mutation, so a copy-on-write list avoids that lock inversion.
    private record Choice(WeakReference<Object> row, String original, PlaylistTagsProto.Entry entry) {}
    private static final CopyOnWriteArrayList<Choice> originals = new CopyOnWriteArrayList<>();
    private static final IdentityHashMap<Object, Object> pending = new IdentityHashMap<>();
    private static volatile WeakReference<Object> lane = new WeakReference<>(null);

    private static String lookup(Object row) {
        for (Choice choice : originals) if (choice.row.get() == row) return choice.original;
        return null;
    }

    static String original(QueueAccess queue, Object row) {
        return queue.patch_atvPrimaryLane() == lane.get() ? lookup(row) : null;
    }

    static PlaylistTagsProto.Entry replacedEntry(QueueAccess queue, Object row) {
        if (lane.get() == queue.patch_atvPrimaryLane())
            for (var choice : originals) if (choice.row.get() == row) return choice.entry;
        return null;
    }

    static boolean protectedAt(QueueAccess queue, int index) {
        if (!PlaylistReplacement.enabled()) return false;
        if (PlaylistReplacement.mapped(queue, index)) return true;
        if (originals.isEmpty() && pending.isEmpty()) return false;
        Object[] rows = queue.patch_atvItems();
        return rows != null && index >= 0 && index < rows.length && (pending.containsKey(rows[index])
                || queue.patch_atvPrimaryLane() == lane.get() && lookup(rows[index]) != null);
    }

    private static <T> T read(Executor executor, Callable<T> action) throws Exception {
        FutureTask<T> task = new FutureTask<>(action);
        executor.execute(task);
        try {
            return task.get(5, TimeUnit.SECONDS);
        } finally {
            task.cancel(false);
        }
    }

    static String replace(Context context, QueueAccess queue, Object selected, String target, BooleanSupplier stillSelected) throws Exception {
        Object scope = queue.patch_atvPrimaryLane();
        String sourceId = queue.patch_atvVideoId(selected);
        if (sourceId.equals(target)) return "Already selected";
        Object ticket = new Object();
        synchronized (AutoSongVersionPatch.queueEditLock) {
            pending.put(selected, ticket);
        }
        try {
            synchronized (AutoSongVersionPatch.queueEditLock) {
                if (!stillSelected.getAsBoolean() || pending.get(selected) != ticket) return "A newer selection is pending";
                return replaceVerified(context, queue, scope, selected, sourceId, target, stillSelected);
            }
        } finally {
            synchronized (AutoSongVersionPatch.queueEditLock) {
                pending.remove(selected, ticket);
            }
        }
    }

    static String replaceVerified(Context context, QueueAccess queue, Object scope, Object selected,
                                  String sourceId, String target, BooleanSupplier stillSelected) throws Exception {
        AutoSongVersionPatch.listenToQueue(queue);
        synchronized (AutoSongVersionPatch.queueEditLock) {
            if (!stillSelected.getAsBoolean() || !sameQueue(queue, scope)) return "Queue selection changed";
            Executor executor = queue.patch_atvExecutor();
            if (executor == null) return "Queue unavailable";
            Object owner = queue.patch_atvPrimaryLane();
            Object[] before = queue.patch_atvItems();
            int current = queue.patch_atvCurrentIndex();
            int position = ManualQueue.index(before, selected);
            if (current < 0 || position < current) return "Queue selection changed";
            if (position == current) {
                if (context == null || !sourceId.equals(VideoInformation.getVideoId())) return "Queue selection changed";
                if (!switchManualInQueue(context, queue, sourceId, target)) return "Native switch could not be confirmed";
                Object[] after = queue.patch_atvItems();
                if (!onlyReplaced(before, after, current) || !target.equals(queue.patch_atvVideoId(after[current])))
                    return "Queue selection changed";
                if (lane.get() != owner) { originals.clear(); lane = new WeakReference<>(owner); }
                var entry = selected instanceof PlaylistReplacement.Row row
                        ? PlaylistTagsProto.entry(PlaylistTagsPatch.serialize(row.patch_playlistPayload())) : null;
                originals.add(new Choice(new WeakReference<>(after[current]), sourceId, entry));
                return "Song replaced";
            }
            return AutoSongVersionPatch.replaceTrack(queue, selected, target, stillSelected);
        }
    }

    static String replaceUpcoming(QueueAccess queue, Object selected, String target,
                                  BooleanSupplier stillSelected) throws Exception {
        synchronized (AutoSongVersionPatch.queueEditLock) {
            Executor executor = queue.patch_atvExecutor();
            Object owner = queue.patch_atvPrimaryLane();
            Object[] before = queue.patch_atvItems();
            int current = queue.patch_atvCurrentIndex();
            int position = ManualQueue.index(before, selected);
            String sourceId = queue.patch_atvVideoId(selected);
            if (executor == null || current < 0 || position <= current || !sameQueue(queue, owner))
                return "Queue selection changed";
            int next = current + 1;
            byte[] command = QueueCommand.encode(target, true);
            boolean sent = read(executor, () -> {
                if (!stillSelected.getAsBoolean() || !sameQueue(queue, owner) || current != queue.patch_atvCurrentIndex()
                        || !sameRows(before, queue.patch_atvItems())) return false;
                queue.patch_atvEnqueue(command);
                return true;
            });
            if (!sent) return "Queue selection changed";
            Object[] added = new Object[1];
            if (!await(() -> {
                if (!sameQueue(queue, owner)) return false;
                Object[] rows = queue.patch_atvItems();
                if (!ManualQueue.inserted(before, rows, next) || !target.equals(queue.patch_atvVideoId(rows[next]))) return false;
                added[0] = rows[next];
                return true;
            }, 4000)) {
                // Only remove an exact, otherwise unchanged insertion; never guess by video ID.
                read(executor, () -> {
                    if (!sameQueue(queue, owner) || current != queue.patch_atvCurrentIndex()) return null;
                    Object[] rows = queue.patch_atvItems();
                    if (ManualQueue.inserted(before, rows, next)
                            && target.equals(queue.patch_atvVideoId(rows[next]))) queue.patch_atvRemove(rows[next]);
                    return null;
                });
                return "Native insertion could not be confirmed";
            }
            Object inserted = added[0];
            boolean committed = false;
            try {
                boolean prepared = read(executor, () -> {
                    Object[] rows = queue.patch_atvItems();
                    if (!stillSelected.getAsBoolean() || !sameQueue(queue, owner) || queue.patch_atvCurrentIndex() != current
                            || !ManualQueue.inserted(before, rows, next) || rows[next] != inserted) return false;
                    if (next != position) queue.patch_atvMove(next, position);
                    return true;
                });
                if (!prepared) return "Queue selection changed";
                int insertedAt = position;
                if (!await(() -> ManualQueue.index(queue.patch_atvItems(), inserted) == insertedAt, 1500))
                    return "Queue move was not confirmed";
                committed = read(executor, () -> {
                    Object[] rows = queue.patch_atvItems();
                    if (!stillSelected.getAsBoolean() || !sameQueue(queue, owner) || !ManualQueue.inserted(before, rows, insertedAt)
                            || rows[insertedAt] != inserted || queue.patch_atvCurrentIndex() != current)
                        return false;
                    queue.patch_atvRemove(selected);
                    return true;
                });
                if (!committed) return "Queue selection changed";
                if (lane.get() != owner) {
                    originals.clear();
                    lane = new WeakReference<>(owner);
                }
                String first = lookup(selected);
                var entry = replacedEntry(queue, selected);
                if (entry == null && selected instanceof PlaylistReplacement.Row r) {
                    byte[] payload = PlaylistTagsPatch.serialize(r.patch_playlistPayload());
                    entry = PlaylistTagsProto.entry(payload);
                }
                originals.removeIf(choice -> choice.row.get() == null || choice.row.get() == selected);
                String originalId = entry != null ? entry.video() : first == null ? sourceId : first;
                originals.add(new Choice(new WeakReference<>(inserted), originalId, entry));
                if (!await(() -> ManualQueue.replaced(before, queue.patch_atvItems(), position, inserted), 1500))
                    return "Queue removal could not be confirmed";
                return "Song replaced";
            } finally {
                if (!committed) read(executor, () -> {
                    if (sameQueue(queue, owner)) {
                        Object[] rows = queue.patch_atvItems();
                        int at = ManualQueue.index(rows, inserted);
                        if (at >= 0 && at != queue.patch_atvCurrentIndex()
                                && ManualQueue.index(rows, selected) >= 0) queue.patch_atvRemove(inserted);
                    }
                    return null;
                });
            }
        }
    }

    private static boolean sameQueue(QueueAccess queue, Object owner) {
        return capturedQueue() == queue && queue.patch_atvLocal() && queue.patch_atvPrimaryLane() == owner;
    }

    private static boolean sameRows(Object[] left, Object[] right) {
        if (left == null || right == null || left.length != right.length) return false;
        for (int i = 0; i < left.length; i++) if (left[i] != right[i]) return false;
        return true;
    }
}
