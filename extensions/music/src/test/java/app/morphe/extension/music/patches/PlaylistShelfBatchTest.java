package app.morphe.extension.music.patches;

import app.morphe.extension.music.patches.lyrics.LyricsTestEnv;
import app.morphe.extension.music.settings.Settings;
import com.google.protobuf.MessageLite;
import java.lang.reflect.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.junit.*;
import static org.junit.Assert.*;

public class PlaylistShelfBatchTest {
    private static final String B = "bXJl5HbHfI0";
    private boolean enabled;
    private Object originalReplaceLabel;
    private final Counts counts = new Counts();
    static class Counts { int serialized, parsed; }
    static byte[] f(int field, byte[] bytes) { return NativePlaylistReplacement.appendBytes(new byte[0], field, bytes); }
    static byte[] t(int field, String value) { return f(field, value.getBytes(StandardCharsets.UTF_8)); }
    static byte[] concat(byte[]... parts) {
        var out = new java.io.ByteArrayOutputStream();
        for (byte[] bytes : parts) out.write(bytes, 0, bytes.length);
        return out.toByteArray();
    }
    static byte[] menu(String id) { return f(17, concat(t(1, "like_toggle_button."), t(2, id))); }
    static byte[] row(String id, String occurrence, String playlist) {
        return concat(f(3, f(1, t(1, "Original " + id))),
                f(5, f(48687757, concat(t(1, id), t(2, playlist), t(13, occurrence)))),
                f(9, f(66439850, menu(id))));
    }
    static Object nativeRow(byte[] bytes, Counts counts) {
        Object[] state = {null};
        return Proxy.newProxyInstance(PlaylistShelfBatchTest.class.getClassLoader(),
                new Class<?>[]{PlaylistShelfBinding.Item.class, MessageLite.class}, (proxy, method, args) -> {
                    return switch (method.getName()) {
                        case "patch_shelfState" -> {
                            if (args != null && args.length == 1) { state[0] = args[0]; yield null; }
                            yield state[0];
                        }
                        case "patch_parseShelf" -> { counts.parsed++; yield nativeRow((byte[])args[0], counts); }
                        case "toByteArray" -> { counts.serialized++; yield bytes; }
                        case "hashCode" -> System.identityHashCode(proxy);
                        case "equals" -> proxy == args[0];
                        case "toString" -> "native row";
                        default -> throw new UnsupportedOperationException(method.getName());
                    };
                });
    }
    record Wrapped(Object row) implements PlaylistShelfBinding.Wrapper {
        public Object patch_shelfRow() { return row; }
        public Object patch_wrapShelf(Object value) { return new Wrapped(value); }
    }
    static class Owner implements PlaylistShelfBinding.Owner {
        final String playlist;
        final List<Object> sources, rows;
        final List<Integer> changed = new ArrayList<>();
        Owner(String playlist, List<Object> rows) {
            this.playlist = playlist; this.sources = rows; this.rows = new ArrayList<>(rows);
        }
        public String patch_shelfPlaylist() { return playlist; }
        public List<Object> patch_shelfSources() { return sources; }
        public List<Object> patch_shelfItems() { return rows; }
        public void patch_updateShelf(int index, Object row) { changed.add(index); rows.set(index, row); }
    }
    static Field field(Class<?> type, String name) throws Exception {
        var f = type.getDeclaredField(name); f.setAccessible(true); return f;
    }
    @Before public void setup() throws Exception {
        LyricsTestEnv.bootstrap();
        var labels = (Map<String, app.morphe.extension.shared.StringRef>) field(app.morphe.extension.shared.StringRef.class,"strings").get(null);
        originalReplaceLabel = labels.put("morphe_music_replace_song", app.morphe.extension.shared.StringRef.constant("Replace song"));
        enabled = Settings.MANUAL_MUSIC_REPLACEMENT.get();
        Settings.MANUAL_MUSIC_REPLACEMENT.save(true);
        field(PlaylistReplacement.class, "session").set(null, null);
        PlaylistReplacement.mappings.clear();
    }
    @After public void cleanup() throws Exception {
        var labels = (Map<String, app.morphe.extension.shared.StringRef>) field(app.morphe.extension.shared.StringRef.class,"strings").get(null);
        if (originalReplaceLabel == null) labels.remove("morphe_music_replace_song");
        else labels.put("morphe_music_replace_song", (app.morphe.extension.shared.StringRef) originalReplaceLabel);
        ((Map<?,?>)field(PlaylistShelfBinding.class, "owners").get(null)).clear();
        PlaylistReplacement.mappings.clear(); Settings.MANUAL_MUSIC_REPLACEMENT.save(enabled);
    }
    @SuppressWarnings("unchecked")
    void mapping(String source, String target) throws Exception {
        var mappings = PlaylistReplacement.mappings;
        mappings.isEmpty();
        ((GlobalSongMappings)field(PlaylistMappings.class, "cache").get(mappings)).put(source, target);
        ((Map<String,PlaylistMappings.Selection>)field(PlaylistMappings.class, "decoded").get(mappings)).put(source,
                new PlaylistMappings.Selection(target, new PlaylistDisplay.Track("Target " + target, "Artist", "https://cover", 123),
                        concat(t(10,target),f(7,f(48687757,t(1,target))), f(19, f(66439850, menu(target))))));
        mappings.version++;
    }
    List<Object> batch(int start, int size, boolean wrapped) throws Exception {
        var result = new ArrayList<Object>();
        for (int i = start; i < start + size; i++) {
            String source = String.format(java.util.Locale.ROOT, "%011d", i);
            mapping(source, B);
            Object row = nativeRow(row(source, "occ" + i, "PL1"), counts);
            result.add(wrapped ? new Wrapped(row) : row);
        }
        return result;
    }
    static byte[] bytes(Object row) {
        return ((MessageLite)(row instanceof Wrapped w ? w.row : row)).toByteArray();
    }
    @Test public void preparedEpisodeMenuSurvivesMissingNativeRowWithoutWideningPageScope() throws Exception {
        String a = "UTOZWO1rGzE";
        byte[] add = f(1, f(77258115, f(3,
                app.morphe.extension.music.patches.jam.QueueCommand.encode(a, false))));
        byte[] original = concat(f(3, f(1, t(1, "Episode"))),
                f(5, f(48687757, concat(t(1, a), t(13, "occ")))), f(9, f(66439850, add)));
        Object source = nativeRow(original, counts);
        Object painted = PlaylistShelfBinding.prepare(source, "PLreadonly");
        byte[] preparedMenu = new ProtoMessage(bytes(painted)).messagePath(9,66439850).serializedBytes();
        assertEquals(a, PlaylistDisplay.playlistMenuEntry(preparedMenu).video());
        assertArrayEquals(add, NativePlaylistReplacement.without(preparedMenu,500000012,500000014,500000015));
        assertNotNull(PlaylistDisplay.scopePreparedMenu(preparedMenu,"VLPLreadonly"));
        assertNull(PlaylistDisplay.scopePreparedMenu(preparedMenu,"VLPLother"));
        assertNull(PlaylistDisplay.scopePreparedMenu(preparedMenu,"FEhome"));
        assertNull(PlaylistDisplay.scopePreparedMenu(add,"VLPLreadonly"));
        assertNull(PlaylistDisplay.scopeShelfMenu(row(B,"other","PLreadonly"),preparedMenu,"VLPLreadonly"));
        byte[] injected = PlaylistReplacement.injectMenu(preparedMenu,"Replace song");
        var items = new ProtoMessage(injected).repeatedMessageField(1);
        assertEquals(2,items.size());
        assertTrue(PlaylistDisplay.isAddToQueue(items.get(0)));
        assertArrayEquals(injected,PlaylistReplacement.injectMenu(injected,"Replace song"));
        assertSame(painted,PlaylistShelfBinding.prepare(painted,"PLreadonly"));
        Settings.MANUAL_MUSIC_REPLACEMENT.save(false);
        assertArrayEquals(original,bytes(PlaylistShelfBinding.prepare(painted,"PLreadonly")));
    }

    @Test public void menuFreePlaylistCardRetainsNativePositionAndOccurrence() throws Exception {
        String source = "UTOZWO1rGzE";
        mapping(source, B);
        byte[] tap = f(48687757, concat(t(1, source), t(2, "PLtest"), t(13, "second"),
                new byte[]{61, 0, 0, 40, 66}));
        Object card = nativeRow(concat(f(3, f(1, t(1, "Original"))), f(5, tap)), counts);
        assertSame(card, PlaylistShelfBinding.prepare(card, "PLother"));
        var rendered = new ProtoMessage(bytes(PlaylistShelfBinding.prepare(card, "PLtest")));
        assertEquals("Target " + B, rendered.messagePath(3, 1).stringField(1));
        assertArrayEquals(tap, rendered.messageField(5).serializedBytes());
        assertTrue(rendered.messageField(9).isEmpty());
    }
    @Test public void unavailableRowGetsOnlyLocalOverflowAndRestoresOriginalWhenDisabled() throws Exception {
        String id = "UTOZWO1rGzE";
        byte[] original = concat(NativePlaylistReplacement.without(row(id,"unavailable-occurrence","PLtest"),9),
                new byte[]{(byte)160,1,2});
        Object source = nativeRow(original, counts);
        Object rendered = PlaylistShelfBinding.prepare(source,"PLtest");
        byte[] changed = bytes(rendered);
        assertArrayEquals(original, NativePlaylistReplacement.without(changed,9));
        assertEquals(2,new ProtoMessage(changed).varintField(20));
        byte[] menu = new ProtoMessage(changed).messagePath(9,66439850).serializedBytes();
        byte[] scoped = PlaylistDisplay.scopeShelfMenu(changed,menu,"VLPLtest");
        assertNotNull(scoped);
        assertNotNull(PlaylistDisplay.scopePreparedMenu(menu,"VLPLtest"));
        assertNull(PlaylistDisplay.scopePreparedMenu(menu,"VLPLother"));
        assertNull(PlaylistDisplay.scopePreparedMenu(menu,"FEhome"));
        byte[] opened = PlaylistReplacement.injectMenu(scoped,"Replace song");
        assertFalse(Arrays.equals(menu,opened));
        assertEquals(1,new ProtoMessage(opened).repeatedMessageField(1).size());
        String token = new ProtoMessage(opened).messagePath(1,66441155).stringField(536870880);
        assertNotEquals("pending",token);
        assertFalse(token.isEmpty());
        assertNull(PlaylistDisplay.scopeShelfMenu(changed,menu,"FEhome"));
        mapping(id,B);
        Object replaced = PlaylistShelfBinding.prepare(rendered,"PLtest");
        byte[] replacement = bytes(replaced);
        assertEquals("Target " + B,new ProtoMessage(replacement).messagePath(3,1).stringField(1));
        assertEquals(0,new ProtoMessage(replacement).varintField(20));
        byte[] replacementMenu = new ProtoMessage(replacement).messagePath(9,66439850).serializedBytes();
        assertNotNull(PlaylistDisplay.scopeShelfMenu(replacement,replacementMenu,"VLPLtest"));
        assertNotNull(PlaylistDisplay.scopePreparedMenu(replacementMenu,"VLPLtest"));
        assertEquals(id,PlaylistDisplay.menuEntry(replacementMenu).video());
        PlaylistReplacement.mappings.clear();
        Object restored = PlaylistShelfBinding.prepare(replaced,"PLtest");
        assertArrayEquals(original,NativePlaylistReplacement.without(bytes(restored),9));
        Settings.MANUAL_MUSIC_REPLACEMENT.save(false);
        assertArrayEquals(original,bytes(PlaylistShelfBinding.prepare(restored,"PLtest")));
    }
    @Test public void unavailableRowWithNoPrimaryActionUsesItsExactNativeSecondaryOccurrence() throws Exception {
        String id = "UTOZWO1rGzE";
        byte[] available = row(id,"unavailable-exact-occurrence","PLtest");
        byte[] secondary = new ProtoMessage(available).messageField(5).serializedBytes();
        byte[] original = concat(NativePlaylistReplacement.without(available,5,9),f(10,secondary),
                new byte[]{(byte)160,1,2});
        Object source = nativeRow(original,counts);
        Object localMenu = PlaylistShelfBinding.prepare(source,"PLtest");
        assertTrue(new ProtoMessage(bytes(localMenu)).messageField(5).isEmpty());
        assertEquals(2,new ProtoMessage(bytes(localMenu)).varintField(20));
        mapping(id,B);
        Object replaced = PlaylistShelfBinding.prepare(localMenu,"PLtest");
        assertArrayEquals(secondary,new ProtoMessage(bytes(replaced)).messageField(5).serializedBytes());
        assertEquals(0,new ProtoMessage(bytes(replaced)).varintField(20));
        assertNull(PlaylistDisplay.unavailableTap(concat(f(10,f(48687757,t(1,id))),
                new byte[]{(byte)160,1,2}),new PlaylistTagsProto.Entry("PLtest","",id)));
        PlaylistReplacement.mappings.clear();
        assertArrayEquals(original,NativePlaylistReplacement.without(bytes(
                PlaylistShelfBinding.prepare(replaced,"PLtest")),9));
    }
    @Test public void disabledFreshBatchDoesNotParseNativeRows() {
        Settings.MANUAL_MUSIC_REPLACEMENT.save(false);
        Object row = nativeRow(row("UTOZWO1rGzE", "disabled", "PLtest"), counts);
        var batch = new ArrayList<>(List.of(row));
        assertSame(batch, PlaylistShelfBinding.batch(batch, "PLtest"));
        assertSame(row, batch.get(0));
        assertEquals(0, counts.serialized);
        assertEquals(0, counts.parsed);
    }
    @Test public void allTenRowsAreReadyBeforeAnyHolderAndUnchangedCacheDoesNoWork() throws Exception {
        var rows = batch(1, 10, true);
        var originals = new ArrayList<>(rows);
        assertSame(rows, PlaylistShelfBinding.batch(rows, "PL1"));
        assertEquals(10, counts.parsed);
        for (int i = 0; i < 10; i++) {
            assertEquals("Target " + B, new ProtoMessage(bytes(rows.get(i))).messagePath(3, 1).stringField(1));
            assertArrayEquals(new ProtoMessage(bytes(originals.get(i))).messageField(5).serializedBytes(),
                    new ProtoMessage(bytes(rows.get(i))).messageField(5).serializedBytes());
        }
        int serialized = counts.serialized;
        var cached = new ArrayList<>(rows);
        PlaylistShelfBinding.batch(rows, "PL1");
        for (int i = 0; i < 10; i++) assertSame(cached.get(i), rows.get(i));
        assertEquals(serialized, counts.serialized); assertEquals(10, counts.parsed);
    }
    @Test public void continuationProcessesOnlyItsNewRows() throws Exception {
        var first = batch(1, 3, false);
        PlaylistShelfBinding.batch(first, "PL1");
        var saved = new ArrayList<>(first);
        var next = batch(4, 10, true);
        int before = counts.parsed;
        PlaylistShelfBinding.batch(next, "PL1");
        assertEquals(10, counts.parsed - before);
        for (int i = 0; i < 3; i++) assertSame(saved.get(i), first.get(i));
    }
    @Test public void cachedModelsRestoreExactOriginalsAndNotifyOnlyMatchingOccurrences() throws Exception {
        String a = "UTOZWO1rGzE", c = "yfgu1ZJEDR4";
        mapping(a, B);
        Object first = nativeRow(row(a, "one", "PL1"), counts);
        Object second = nativeRow(row(a, "two", "PL1"), counts);
        Object other = nativeRow(row(c, "other", "PL1"), counts);
        var owner = new Owner("PL1", new ArrayList<>(List.of(first, other, second)));
        PlaylistShelfBinding.register(owner); // Cache path: there was no new batch callback.
        assertEquals(List.of(0, 1, 2), owner.changed); // Initial batch also scopes unmapped menus.
        Object untouched = owner.rows.get(1);
        owner.changed.clear();
        var entry = new PlaylistTagsProto.Entry("PL1", "one", a);
        PlaylistReplacement.mappings.remove(entry);
        PlaylistShelfBinding.refresh(entry, null);
        assertEquals(List.of(0, 2), owner.changed);
        assertSame(untouched,owner.rows.get(1));
        for (int i : new int[]{0,2}) {
            byte[] restored = PlaylistDisplay.path(bytes(owner.rows.get(i)),
                    menu -> NativePlaylistReplacement.without(menu,500000012,500000014,500000015),9,66439850);
            assertArrayEquals(bytes(i == 0 ? first : second),restored);
            assertSame(owner.rows.get(i),owner.sources.get(i));
        }
    }
    @Test public void independentMappingsNeverChainOnCachedNativeRows() throws Exception {
        String a = "UTOZWO1rGzE", c = "yfgu1ZJEDR4";
        mapping(a, B); mapping(B, c);
        var rows = new ArrayList<>(List.of(nativeRow(row(a, "a", "PL1"), counts),
                nativeRow(row(B, "b", "PL1"), counts)));
        PlaylistShelfBinding.batch(rows, "PL1");
        assertEquals("Target " + B, new ProtoMessage(bytes(rows.get(0))).messagePath(3, 1).stringField(1));
        assertEquals("Target " + c, new ProtoMessage(bytes(rows.get(1))).messagePath(3, 1).stringField(1));
        PlaylistReplacement.mappings.version++;
        PlaylistShelfBinding.batch(rows, "PL1");
        assertEquals("Target " + B, new ProtoMessage(bytes(rows.get(0))).messagePath(3, 1).stringField(1));
    }

    @Test public void globalMappingUpdatesOtherPlaylistAndToggleRestoresWithoutNetwork() throws Exception {
        String a = "UTOZWO1rGzE";
        Object first = nativeRow(row(a, "one", "PL1"), counts);
        Object second = nativeRow(row(a, "two", "PL2"), counts);
        var one = new Owner("PL1", new ArrayList<>(List.of(first)));
        var two = new Owner("PL2", new ArrayList<>(List.of(new Wrapped(second))));
        PlaylistShelfBinding.register(one); PlaylistShelfBinding.register(two);
        one.changed.clear(); two.changed.clear();
        mapping(a, B);
        PlaylistShelfBinding.refresh(new PlaylistTagsProto.Entry("PL1", "one", a), null);
        assertEquals(List.of(0), one.changed); assertEquals(List.of(0), two.changed);
        Settings.MANUAL_MUSIC_REPLACEMENT.save(false);
        PlaylistShelfBinding.refresh(null, null);
        assertSame(first, one.rows.get(0)); assertSame(second, ((Wrapped)two.rows.get(0)).row);
        Settings.MANUAL_MUSIC_REPLACEMENT.save(true);
        PlaylistShelfBinding.refresh(null, null);
        assertEquals("Target " + B, new ProtoMessage(bytes(one.rows.get(0))).messagePath(3, 1).stringField(1));
    }
}
