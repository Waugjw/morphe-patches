package app.morphe.extension.music.patches;

import android.content.Context;
import android.content.ContextWrapper;
import android.media.QueueTestAudioManager;
import app.morphe.extension.music.patches.jam.QueueCommand;
import app.morphe.extension.music.patches.lyrics.LyricsTestEnv;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.music.shared.VideoInformation;
import app.morphe.extension.shared.Utils;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import org.junit.*;
import static org.junit.Assert.*;

/** Exercises queue identity, player selection and callback order, not display metadata. */
public final class ReplacementPlaybackRegressionTest {
    private static final String A = "UTOZWO1rGzE", B = "bXJl5HbHfI0", C = "yfgu1ZJEDR4";
    private Context oldContext;
    private boolean oldManual, oldAuto;
    private String oldVideo;
    private final Queue queue = new Queue();

    static Field field(Class<?> type, String name) throws Exception {
        Field f = type.getDeclaredField(name); f.setAccessible(true); return f;
    }
    static Object call(Class<?> type, String name, Class<?>[] types, Object... args) throws Exception {
        var m = type.getDeclaredMethod(name, types); m.setAccessible(true); return m.invoke(null, args);
    }
    static byte[] text(int field, String value) {
        return NativePlaylistReplacement.appendBytes(new byte[0], field, value.getBytes(StandardCharsets.UTF_8));
    }
    record Row(String id, String occurrence) implements PlaylistReplacement.Row {
        @Override public Object patch_playlistPayload() {
            byte[] watch = NativePlaylistReplacement.appendBytes(text(1, id), 2, "PLtest".getBytes(StandardCharsets.UTF_8));
            watch = NativePlaylistReplacement.appendBytes(watch, 13, occurrence.getBytes(StandardCharsets.UTF_8));
            byte[] data = NativePlaylistReplacement.appendBytes(new byte[0], 48687757, watch);
            try { return app.morphe.extension.shared.innertube.Menu.MenuRenderer.parseFrom(data); }
            catch (Exception e) { throw new AssertionError(e); }
        }
    }
    static final class Queue implements EnableAudioVideoSwitchPatch.QueueAccess {
        final List<Object> rows = new ArrayList<>(List.of(new Row(A, "tap"), new Row(C, "next")));
        int index, enqueues, switches;
        boolean confirmPlayer = true;
        String playing = C;
        public void patch_atvEnqueue(byte[] bytes) {
            enqueues++;
            rows.add(index + 1, new Row(QueueCommand.decode(bytes)[0], "insert" + enqueues));
        }
        void next() {
            switches++; index++;
            if (!confirmPlayer) return;
            playing = patch_atvVideoId(rows.get(index));
            try { field(VideoInformation.class, "videoId").set(null, playing); }
            catch (Exception e) { throw new AssertionError(e); }
        }
        public Executor patch_atvExecutor() { return Runnable::run; }
        public int patch_atvCurrentIndex() { return index; }
        public Object[] patch_atvItems() { return rows.toArray(); }
        public String patch_atvVideoId(Object row) { return ((Row)row).id(); }
        public void patch_atvRemove(Object row) {
            int at = ManualQueue.index(rows.toArray(), row); rows.remove(at); if (at < index) index--;
        }
        public void patch_atvMove(int from, int to) { rows.add(to, rows.remove(from)); }
        public Object patch_atvPrimaryLane() { return this; }
        public void patch_atvAddListener(Object lane, Object listener) {}
        public boolean patch_atvLocal() { return true; }
    }

    @Before public void setup() throws Exception {
        LyricsTestEnv.bootstrap();
        oldManual = Settings.MANUAL_MUSIC_REPLACEMENT.get(); oldAuto = Settings.AUTO_SONG_VERSION.get();
        Settings.MANUAL_MUSIC_REPLACEMENT.save(true); Settings.AUTO_SONG_VERSION.save(false);
        oldContext = Utils.getContext(); oldVideo = VideoInformation.getVideoId();
        var audio = new QueueTestAudioManager(queue::next);
        field(Utils.class, "context").set(null, new ContextWrapper(oldContext) {
            @Override public java.io.File getDatabasePath(String name) { return new java.io.File(oldContext.getFilesDir(), "empty-databases/" + name); }
            @Override public android.content.SharedPreferences getSharedPreferences(String name, int mode) { return oldContext.getSharedPreferences(name, mode); }
            @Override public Object getSystemService(String name) { return Context.AUDIO_SERVICE.equals(name) ? audio : null; }
        });
        field(VideoInformation.class, "videoId").set(null, C);
        EnableAudioVideoSwitchPatch.capture(queue);
        field(PlaylistReplacement.class, "session").set(null, null);
    }
    @After public void teardown() throws Exception {
        field(PlaylistReplacement.class, "session").set(null, null);
        field(Utils.class, "context").set(null, oldContext);
        field(VideoInformation.class, "videoId").set(null, oldVideo);
        PlaylistReplacement.mappings.clear();
        Settings.MANUAL_MUSIC_REPLACEMENT.save(oldManual); Settings.AUTO_SONG_VERSION.save(oldAuto);
        ((Map<?,?>)field(AutoSongVersionPatch.class, "songVersions").get(null)).clear();
    }
    @SuppressWarnings("unchecked")
    private Object tapWithMapping() throws Exception {
        // Install a validated persisted choice without a network request in this queue test.
        PlaylistReplacement.mappings.isEmpty();
        var cache = (GlobalSongMappings)field(PlaylistMappings.class, "cache").get(PlaylistReplacement.mappings);
        cache.put(A, B);
        var choices = (Map<String, PlaylistMappings.Selection>)field(PlaylistMappings.class, "decoded").get(PlaylistReplacement.mappings);
        choices.put(A, new PlaylistMappings.Selection(B, new PlaylistDisplay.Track("B", "artist", "cover", 120), new byte[0]));
        PlaylistReplacement.begin("PLtest", "tap", A);
        return field(PlaylistReplacement.class, "session").get(null);
    }
    private static void scan(Object session) throws Exception {
        call(PlaylistReplacement.class, "scan", new Class<?>[]{session.getClass()}, session);
    }

    @Test public void earlyQueueThenPlayerConfirmationPreservesTapAndSwitchesExactlyOnce() throws Exception {
        Object session = tapWithMapping();
        scan(session); // queue=A, player still=C, exactly the reported callback order
        assertEquals(0, queue.enqueues);
        assertTrue(field(session.getClass(), "switchTapped").getBoolean(session));
        assertTrue(((Map<?,?>)field(session.getClass(), "attempted").get(session)).isEmpty());
        queue.playing = A; field(VideoInformation.class, "videoId").set(null, A);
        var running = (java.util.concurrent.atomic.AtomicBoolean)field(PlaylistReplacement.class, "running").get(null);
        var changed = (java.util.concurrent.atomic.AtomicBoolean)field(PlaylistReplacement.class, "changed").get(null);
        running.set(true); changed.set(false);
        try {
            call(AutoSongVersionPatch.class, "autoSwitchToSongVersion", new Class<?>[]{String.class}, A);
            assertTrue("Existing player callback wakes manual replacement even with Auto off", changed.get());
        } finally { running.set(false); changed.set(false); }
        scan(session); // same scan scheduled by that existing callback
        assertEquals(B, queue.playing);
        assertEquals(B, queue.patch_atvVideoId(queue.rows.get(0)));
        assertEquals(0, queue.index); assertEquals(2, queue.rows.size());
        assertEquals(1, queue.switches);
        assertFalse(field(session.getClass(), "switchTapped").getBoolean(session));
        scan(session);
        assertEquals(1, queue.enqueues);
    }

    @Test public void nativeQueueSelectionAloneDoesNotConsumeTapBeforePlayerConfirmation() throws Exception {
        Object session = tapWithMapping();
        queue.playing = A; field(VideoInformation.class, "videoId").set(null, A);
        queue.confirmPlayer = false;
        scan(session); // native selection reaches B; player callback is still A
        assertEquals(B, queue.patch_atvVideoId(queue.rows.get(queue.index)));
        assertEquals(A, VideoInformation.getVideoId());
        assertTrue(field(session.getClass(), "switchTapped").getBoolean(session));
        scan(session);
        assertEquals(1, queue.enqueues); // do not enqueue B again while waiting for its callback
        queue.playing = B; field(VideoInformation.class, "videoId").set(null, B);
        scan(session);
        assertFalse(field(session.getClass(), "switchTapped").getBoolean(session));
        assertEquals(1, queue.switches);
    }

    @Test public void failedPreconditionCanRetryOnNextNativeEvent() throws Exception {
        Object session = tapWithMapping();
        queue.playing = A; field(VideoInformation.class, "videoId").set(null, A);
        Context context = Utils.getContext();
        try {
            field(Utils.class, "context").set(null, null);
            scan(session);
            assertEquals(0, queue.enqueues);
            assertTrue(field(session.getClass(), "switchTapped").getBoolean(session));
            assertTrue(((Map<?,?>)field(session.getClass(), "attempted").get(session)).isEmpty());
        } finally { field(Utils.class, "context").set(null, context); }
        scan(session);
        assertEquals(B, queue.playing); assertEquals(1, queue.switches);
    }

    @Test public void nativeReaderDoesNotBlockBehindWorkerWaitingForPlayer() throws Exception {
        var executor = Executors.newSingleThreadExecutor();
        try {
            synchronized (AutoSongVersionPatch.queueEditLock) {
                Future<Boolean> result = executor.submit(() -> PlaylistReplacement.mapped(queue, 0));
                assertFalse("An unrelated row must not block the native/player callback", result.get(1, TimeUnit.SECONDS));
            }
        } finally { executor.shutdownNow(); }
    }

    @SuppressWarnings("unchecked")
    @Test public void autoVersionWithoutMappingChangesBothPlayerAndNativeSelectedRow() throws Exception {
        ((Map<String,String>)field(AutoSongVersionPatch.class, "songVersions").get(null)).put(A, B);
        queue.playing = A; field(VideoInformation.class, "videoId").set(null, A);
        assertFalse(ManualSongReplacement.protectedAt(queue, 0));
        assertEquals(true, call(AutoSongVersionPatch.class, "switchCurrentToSong",
                new Class<?>[]{EnableAudioVideoSwitchPatch.QueueAccess.class, String.class}, queue, A));
        assertEquals(B, queue.playing);
        assertEquals(B, VideoInformation.getVideoId());
        assertEquals(B, queue.patch_atvVideoId(queue.rows.get(queue.index)));
        assertEquals(0, queue.index); assertEquals(2, queue.rows.size());
    }

    @Test public void metadataLookupMustNotDisableAutoVersionForUnmappedTracks() throws Exception {
        Class<?> request = Arrays.stream(ReplacementPreview.class.getDeclaredClasses())
                .filter(c -> c.getSimpleName().equals("Request")).findFirst().orElseThrow();
        var ctor = request.getDeclaredConstructors()[0]; ctor.setAccessible(true);
        var pending = field(ReplacementPreview.class, "pending");
        Object previous = pending.get(null);
        try {
            pending.set(null, ctor.newInstance(PlaylistReplacement.editRevision.get(), new java.lang.ref.WeakReference<>(null)));
            assertTrue(ReplacementPreview.verifying());
            assertFalse(PlaylistReplacement.mapped(queue, 0));
            autoVersionWithoutMappingChangesBothPlayerAndNativeSelectedRow();
            autoUpcomingNativeReplacementIsWhatNextActuallyPlays();
        } finally { pending.set(null, previous); }
    }

    @Test public void autoUpcomingNativeReplacementIsWhatNextActuallyPlays() throws Exception {
        queue.index = 0; queue.playing = C;
        field(VideoInformation.class, "videoId").set(null, C);
        queue.rows.set(0, new Row(C, "current")); queue.rows.set(1, new Row(A, "next"));
        Object current = queue.rows.get(0);
        assertEquals(true, call(AutoSongVersionPatch.class, "replaceTrack",
                new Class<?>[]{EnableAudioVideoSwitchPatch.QueueAccess.class, Executor.class,
                        String.class, int.class, int.class, String.class, String.class},
                queue, queue.patch_atvExecutor(), C, 0, 1, A, B));
        assertSame(current, queue.rows.get(0)); assertEquals(C, queue.playing);
        assertEquals(B, queue.patch_atvVideoId(queue.rows.get(1)));
        queue.next();
        assertEquals(B, queue.playing); assertEquals(B, VideoInformation.getVideoId());
    }
}
