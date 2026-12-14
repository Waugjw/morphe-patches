package app.morphe.extension.music.patches;

import android.content.Context;
import com.google.protobuf.MessageLite;
import org.json.JSONObject;
import org.junit.*;
import java.lang.reflect.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import app.morphe.extension.music.patches.lyrics.LyricsTestEnv;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.StringRef;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.Setting;
import static org.junit.Assert.*;

public class UnavailableReplacementTest {
    static final String A = "UTOZWO1rGzE", B = "bXJl5HbHfI0", C = "U2do6ndKTDs";
    static byte[] f(int n, byte[] b) { return PlaylistDisplay.append(new byte[0],n,b); }
    static byte[] t(int n,String s) { return f(n,s.getBytes(StandardCharsets.UTF_8)); }
    static byte[] join(byte[]... bs) { var out=new java.io.ByteArrayOutputStream(); for(byte[] b:bs)out.write(b,0,b.length);return out.toByteArray(); }
    static byte[] text(String s) { return f(1,t(1,s)); }
    static byte[] watch(String id,String pl,String occ) { return f(48687757,join(t(1,id),t(2,pl),t(13,occ))); }
    static byte[] renderer(String id) { return join(f(1,text("Title "+id)), f(2,text("Artist")), f(4,text("2:03")),
            f(3,f(1,t(1,"https://i.ytimg.com/vi/"+id+"/default.jpg"))),t(10,id),f(7,watch(id,"","")),
            f(19,f(66439850,f(1,f(66441108,f(3,f(163162354,app.morphe.extension.music.shared.QueueAddEndpoints.videoAtEnd(id)))))))); }
    static byte[] unavailable(String id,String playlist,String occurrence) { return join(f(3,text("Unavailable")),f(10,watch(id,playlist,occurrence)),
            f(1,f(164480666,join(f(1,f(1,t(1,"https://old/cover"))),t(9,"unavailable-overlay")))),new byte[]{(byte)160,1,2}); }
    static Field field(Class<?> c,String n) throws Exception { var f=c.getDeclaredField(n);f.setAccessible(true);return f; }
    static Object row(byte[] b) { Object[] state={null};return Proxy.newProxyInstance(UnavailableReplacementTest.class.getClassLoader(),
            new Class<?>[]{PlaylistShelfBinding.Item.class,MessageLite.class},(p,m,a)->switch(m.getName()) {
                case "toByteArray" -> b;
                case "patch_shelfState" -> { if(a!=null&&a.length==1){state[0]=a[0];yield null;}yield state[0]; }
                case "patch_parseShelf" -> row((byte[])a[0]);
                case "hashCode" -> System.identityHashCode(p);
                case "equals" -> p==a[0];
                default -> throw new UnsupportedOperationException(m.getName());
            }); }
    static byte[] bytes(Object row){return ((MessageLite)row).toByteArray();}
    static Object prepare(Object row,String playlist){var rows=new ArrayList<>(List.of(row));PlaylistShelfBinding.batch(rows,playlist);return rows.get(0);}
    boolean enabled;
    final Map<String,Object> labels=new HashMap<>();
    @Before public void setup() throws Exception {
        LyricsTestEnv.bootstrap(); enabled=Settings.MANUAL_MUSIC_REPLACEMENT.get();Settings.MANUAL_MUSIC_REPLACEMENT.save(true);
        field(ManualSongReplacementPatch.class,"session").set(null,null);
        ReplacementMappings.clear();
        var strings=(Map<String,StringRef>)field(StringRef.class,"strings").get(null);
        for(String k:List.of("morphe_music_replace_song","morphe_music_replace_song_edit"))labels.put(k,strings.put(k,StringRef.constant(k)));
    }
    @After public void cleanup() throws Exception {
        ReplacementMappings.clear();Settings.MANUAL_MUSIC_REPLACEMENT.save(enabled);
        var strings=(Map<String,StringRef>)field(StringRef.class,"strings").get(null);
        for(var e:labels.entrySet())if(e.getValue()==null)strings.remove(e.getKey());else strings.put(e.getKey(),(StringRef)e.getValue());
    }
    @Test public void h3OccurrenceOnlyMenuNeverBecomesAVideoId() {
        String occurrence = "abcdefghijk"; // Even an 11-character occurrence is not a video ID.
        byte[] toast = f(76_623_563, f(1, t(1, "Unavailable")));
        byte[] original = join(f(3, text("Unavailable source")), f(5, toast),
                f(12, t(1, occurrence)), new byte[]{(byte)160, 1, 2});
        Object shown = prepare(row(original), "PLtest");
        var source = PlaylistShelfBinding.boundEntry(shown);
        assertNotNull(source);
        assertEquals("PLtest", source.playlist());
        assertEquals(occurrence, source.occurrence());
        assertEquals("", source.video());
        var nativeRow = new ProtoMessage(bytes(shown));
        assertEquals(2, nativeRow.varintField(20));
        assertArrayEquals(toast, nativeRow.messageField(5).serializedBytes());
        var menu = nativeRow.messagePath(9, 66_439_850).repeatedMessageField(1);
        assertEquals(1, menu.size());
        var action = menu.get(0).messageField(66_441_155);
        assertEquals(1, action.repeatedMessageField(536_870_903).size());
        assertEquals("", action.stringField(536_870_903));
        assertEquals("PLtest", action.messageField(PlaylistEntryDiagnostics.H3_MENU_KEY).stringField(1));
        assertEquals(occurrence, action.messageField(PlaylistEntryDiagnostics.H3_MENU_KEY).stringField(2));
        assertSame(shown, prepare(shown, "PLtest"));
        assertNull(ReplacementMappings.target(occurrence));
        Settings.MANUAL_MUSIC_REPLACEMENT.save(false);
        assertArrayEquals(original, bytes(prepare(shown, "PLtest")));
        Object unrelated = row(original);
        Settings.MANUAL_MUSIC_REPLACEMENT.save(true);
        assertSame(unrelated, prepare(unrelated, "FEmusic_home"));
    }

    @Test public void occurrenceMappingIsPersistentAndIndependentOfVideoIds() throws Exception {
        String occurrence = "abcdefghijk";
        String key = OccurrenceReplacement.key("PLtest", occurrence);
        assertFalse(ReplacementMappings.isVideoId(key));
        assertTrue(ReplacementMappings.isSourceKey(key));
        assertEquals("", OccurrenceReplacement.source(key).video());
        assertNotEquals(key, OccurrenceReplacement.key("PLother", occurrence));
        assertFalse(ReplacementMappings.isSourceKey("occ:" + occurrence));
        assertTrue(ReplacementMappings.put(key, B, renderer(B)));
        assertTrue(ReplacementMappings.put(occurrence, C, renderer(C)));
        assertEquals(B, ReplacementMappings.target(new PlaylistTagsProto.Entry("PLtest", occurrence, "")));
        assertEquals(C, ReplacementMappings.target(occurrence));
        JSONObject backup = ReplacementMappings.backup();
        assertEquals(3, backup.getInt("version"));
        ReplacementMappings.clear();
        ReplacementMappings.restore(backup);
        assertArrayEquals(renderer(B), ReplacementMappings.selection(key).renderer());
        ((Map<?,?>)field(ReplacementMappings.class,"selections").get(null)).clear();
        field(ReplacementMappings.class,"preferences").set(null,null);
        assertEquals(B, ReplacementMappings.target(key));
    }

    @Test public void occurrenceReplacementUsesNativeTargetMetadataMenuAndCommandsAndRestores() {
        String occurrence = "unavailable-slot";
        String key = OccurrenceReplacement.key("PLtest", occurrence);
        byte[] toast = f(76_623_563, f(1, t(1,"Unavailable")));
        byte[] original = join(f(3,text("Original unavailable title")),f(5,toast),
                f(12,join(t(1,occurrence),t(6,"original-like-entity"))),
                f(1,f(164480666,t(9,"unavailable-overlay"))),
                f(17,f(178386532,f(1,f(178831815,t(1,"source-warning-overlay"))))),new byte[]{(byte)160,1,2});
        Object shown = prepare(row(original),"PLtest");
        assertTrue(ReplacementMappings.put(key,B,renderer(B)));
        shown = prepare(shown,"PLtest");
        var nativeRow = new ProtoMessage(bytes(shown));
        assertEquals("Title "+B,nativeRow.messagePath(3,1).stringField(1));
        assertEquals("Artist • 2:03",nativeRow.messagePath(4,1).stringField(1));
        assertEquals(B,nativeRow.messagePath(18,1).utf8Text());
        assertEquals(0,nativeRow.varintField(20));
        assertTrue(nativeRow.messagePath(1,164480666,9).isEmpty());
        assertTrue(nativeRow.repeatedMessageField(17).isEmpty());
        assertEquals(occurrence,nativeRow.messageField(12).stringField(1));
        assertTrue(nativeRow.messageField(12).messageField(6).isEmpty());
        byte[] command = nativeRow.messageField(5).serializedBytes();
        var watch = new ProtoMessage(command).messageField(48687757);
        assertEquals(B,watch.stringField(1));
        assertTrue(watch.stringField(2).isEmpty());
        assertTrue(watch.stringField(13).isEmpty());
        assertEquals(occurrence,OccurrenceReplacement.commandSource(command).occurrence());
        var items = nativeRow.messagePath(9,66439850).repeatedMessageField(1);
        assertEquals(2,items.size());
        assertEquals(B,items.get(0).messagePath(66441108,3,163162354,1).stringField(1));
        assertEquals("morphe_music_replace_song_edit",items.get(1).messagePath(66441155,1,1).stringField(1));
        assertEquals(occurrence,items.get(1).messagePath(66441155,PlaylistEntryDiagnostics.H3_MENU_KEY).stringField(2));
        assertTrue(ReplacementMappings.put(key,C,renderer(C)));
        shown=prepare(shown,"PLtest");
        assertEquals("Title "+C,new ProtoMessage(bytes(shown)).messagePath(3,1).stringField(1));
        // Native serialized caches do not preserve injected Java State fields.
        shown = prepare(row(bytes(shown)), "PLtest");
        assertEquals(occurrence, PlaylistShelfBinding.boundEntry(shown).occurrence());
        assertEquals("", PlaylistShelfBinding.boundEntry(shown).video());
        ReplacementMappings.remove(key);
        var restored=new ProtoMessage(bytes(prepare(shown,"PLtest")));
        assertEquals(2,restored.varintField(20));
        assertArrayEquals(toast,restored.messageField(5).serializedBytes());
        assertEquals("Original unavailable title",restored.messagePath(3,1).stringField(1));
        assertEquals("unavailable-overlay",restored.messagePath(1,164480666).stringField(9));
    }

    @Test public void nativeQueuePlaceholderIsReplacedInPlaceWithoutVideoIdOrChaining() {
        String occurrence="queue-slot", key=OccurrenceReplacement.key("PLtest",occurrence);
        var sourceEntry=new PlaylistTagsProto.Entry("PLtest",occurrence,"");
        byte[] original=join(f(1,text("Unavailable")), f(7,f(48687757,OccurrenceReplacement.playlistWatch(sourceEntry))));
        assertTrue(ReplacementMappings.put(key,B,renderer(B)));
        assertTrue(ReplacementMappings.put(B,C,renderer(C)));
        for(byte[] input:List.of(original,f(1,f(51779701,original)))) {
            Object changed=QueueOrigin.prepare(payload(input));
            var result=QueueOrigin.renderer(bytes(changed));
            assertEquals(B,result.stringField(10));
            assertEquals(sourceEntry,OccurrenceReplacement.commandSource(result.messageField(7).serializedBytes()));
            assertEquals(B,result.messagePath(7,48687757).stringField(1));
            assertTrue(result.messagePath(7,48687757).stringField(2).isEmpty());
            assertSame(changed,QueueOrigin.prepare(changed));
            Settings.MANUAL_MUSIC_REPLACEMENT.save(false);
            assertArrayEquals(input,bytes(QueueOrigin.prepare(changed)));
            Settings.MANUAL_MUSIC_REPLACEMENT.save(true);
        }
    }

    @Test public void occurrenceMediaAndNextUseSeparateNativeIdentities() {
        String key=OccurrenceReplacement.key("PLtest","slot");
        assertTrue(ReplacementMappings.put(key,B,renderer(B)));
        var entry=new PlaylistTagsProto.Entry("PLtest","slot","");
        byte[] command=OccurrenceReplacement.navigation(renderer(B),entry);
        boolean crossfade=Settings.CROSSFADE_ENABLED.get();
        try { for (boolean enabled : new boolean[]{false,true}) {
            Settings.CROSSFADE_ENABLED.save(enabled);
        Descriptor media=(Descriptor)ReplacementPlayback.prepare(new Descriptor(command,command,null));
        assertEquals(B,new ProtoMessage(media.progress()).messageField(48687757).stringField(1));
        assertTrue(new ProtoMessage(media.progress()).messageField(48687757).stringField(2).isEmpty());
        assertEquals(B,new ProtoMessage(media.command()).messageField(48687757).stringField(1));
        assertArrayEquals(command,media.command());
        assertSame(media,ReplacementPlayback.prepare(media));
        byte[] staleCommand=OccurrenceReplacement.navigation(renderer(C),entry);
        Descriptor stale=(Descriptor)ReplacementPlayback.prepare(new Descriptor(staleCommand,staleCommand,null));
        assertArrayEquals(command,stale.command());
        assertEquals(B,new ProtoMessage(stale.progress()).messageField(48687757).stringField(1));
        Descriptor next=(Descriptor)ReplacementPlayback.queueOrigin(media);
        var watch=new ProtoMessage(next.progress()).messageField(48687757);
        assertEquals("",watch.stringField(1));
        assertEquals("PLtest",watch.stringField(2));
        assertEquals("slot",watch.stringField(13));
        }} finally { Settings.CROSSFADE_ENABLED.save(crossfade); }
    }

    @Test public void restoredUnavailableQueueItemIsRemovedLocallyWithoutInterruptingCurrent() throws Exception {
        var entry = new PlaylistTagsProto.Entry("PLtest", "restore-slot", "");
        String key = OccurrenceReplacement.key(entry.playlist(), entry.occurrence());
        assertTrue(ReplacementMappings.put(key, B, renderer(B)));
        byte[] original = f(7, f(48687757, OccurrenceReplacement.playlistWatch(entry)));
        Object marked = QueueOrigin.prepare(payload(original));
        Object row = Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{ManualSongReplacementPatch.Row.class}, (p,m,a) -> switch(m.getName()) {
                    case "patch_playlistPayload" -> marked;
                    case "equals" -> p == a[0];
                    case "hashCode" -> System.identityHashCode(p);
                    default -> null;
                });
        Object current = new Object(), lane = new Object();
        var items = new ArrayList<>(List.of(current, row));
        var queue = (EnableAudioVideoSwitchPatch.QueueAccess) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{EnableAudioVideoSwitchPatch.QueueAccess.class}, (p,m,a) -> switch(m.getName()) {
                    case "patch_atvItems" -> items.toArray();
                    case "patch_atvCurrentIndex" -> 0;
                    case "patch_atvPrimaryLane" -> lane;
                    case "patch_atvLocal" -> true;
                    case "patch_atvExecutor" -> (java.util.concurrent.Executor) Runnable::run;
                    case "patch_atvRemove" -> { items.remove(a[0]); yield null; }
                    default -> null;
                });
        var ref = field(EnableAudioVideoSwitchPatch.class,"queue"); Object old = ref.get(null);
        try {
            ref.set(null,new java.lang.ref.WeakReference<>(queue));
            ReplacementMappings.remove(key);
            assertTrue(ManualSongReplacement.removeUnavailable(queue,row,()->true));
            assertEquals(1,items.size()); assertSame(current,items.get(0));
            items.clear(); items.add(row);
            assertFalse(ManualSongReplacement.removeUnavailable(queue,row,()->true));
            assertEquals(1,items.size());
        } finally { ref.set(null,old); }
    }

    @Test public void unavailableRemainsDisabledButHasOneReplaceAction() {
        byte[] original=unavailable(A,"PLtest","one");Object source=row(original),shown=prepare(source,"PLtest");
        var p=new ProtoMessage(bytes(shown));assertEquals(2,p.varintField(20));assertEquals(2,p.varintField(13));assertTrue(p.messageField(5).isEmpty());
        var items=p.messagePath(9,66439850).repeatedMessageField(1);assertEquals(1,items.size());
        assertEquals(A,items.get(0).messageField(66441155).stringField(536870903));
        assertArrayEquals(original,PlaylistDisplay.without(bytes(shown),9,13));
        assertSame(shown,prepare(shown,"PLtest"));
        Settings.MANUAL_MUSIC_REPLACEMENT.save(false);assertArrayEquals(original,bytes(prepare(shown,"PLtest")));
        assertSame(source,prepare(source,"PLtest"));
        assertNull(PlaylistShelfBinding.entry(original,"VLPLother"));
        assertSame(source,prepare(source,"OLAK5uyAlbum"));
    }
    @Test public void replacementAndRestoreReuseOriginalRowAndNativeCommand() {
        byte[] original=unavailable(A,"PLtest","one");Object source=prepare(row(original),"PLtest");
        assertTrue(ReplacementMappings.put(A,B,renderer(B)));
        Object shown=prepare(source,"PLtest");var p=new ProtoMessage(bytes(shown));
        assertEquals(0,p.varintField(20));assertEquals("Title "+B,p.messagePath(3,1).stringField(1));
        assertEquals("Artist • 2:03",p.messagePath(4,1).stringField(1));
        assertEquals(A,p.messagePath(5,48687757).stringField(1));
        assertEquals("one",p.messagePath(5,48687757).stringField(13));
        assertTrue(p.messagePath(1,164480666,9).isEmpty());
        assertArrayEquals(original,PlaylistShelfBinding.originalBytes(shown));
        var items=p.messagePath(9,66439850).repeatedMessageField(1);assertEquals(2,items.size());
        assertEquals(A,items.get(1).messageField(66441155).stringField(536870903));
        ReplacementMappings.remove(A);var restored=new ProtoMessage(bytes(prepare(shown,"PLtest")));
        assertEquals(2,restored.varintField(20));assertTrue(restored.messageField(5).isEmpty());
        assertArrayEquals(original,PlaylistDisplay.without(restored.serializedBytes(),9,13));
    }
    @Test public void unavailableToastCommandDoesNotHideSecondaryIdentityOrRemainAfterReplacement() {
        byte[] disabled = f(98765432, t(1, "unavailable toast command"));
        byte[] original = join(unavailable(A, "PLcollaborative", "one"), f(5, disabled), new byte[]{104, 0});
        Object source = prepare(row(original), "PLcollaborative");
        var unavailable = new ProtoMessage(bytes(source));
        assertEquals(2, unavailable.varintField(13));
        assertEquals(2, unavailable.varintField(20));
        assertArrayEquals(disabled, unavailable.messageField(5).serializedBytes());
        assertTrue(ReplacementMappings.put(A, B, renderer(B)));
        Object shown = prepare(source, "PLcollaborative");
        var playable = new ProtoMessage(bytes(shown));
        assertEquals(0, playable.varintField(20));
        assertArrayEquals(watch(A, "PLcollaborative", "one"), playable.messageField(5).serializedBytes());
        ReplacementMappings.remove(A);
        var restored = new ProtoMessage(bytes(prepare(shown, "PLcollaborative")));
        assertEquals(2, restored.varintField(20));
        assertArrayEquals(disabled, restored.messageField(5).serializedBytes());
        Settings.MANUAL_MUSIC_REPLACEMENT.save(false);
        assertArrayEquals(original, bytes(prepare(shown, "PLcollaborative")));
    }

    @Test public void unavailableHeaderWithoutWatchOrContentIdGetsARealReplaceItem() {
        byte[] menu = PlaylistEpisodeMenuTest.likeHeader(A);
        byte[] disabled = f(98765432, t(1, "unavailable toast"));
        byte[] original = join(f(3, text("Unavailable")), f(5, disabled), f(9, f(66439850, menu)),
                new byte[]{104, 2, (byte)160, 1, 2});
        for (boolean wrapped : new boolean[]{false, true}) {
            Object source = row(original);
            Object shown = prepare(wrapped ? new ShelfWrapper(source) : source, "PLcollaborative");
            Object nativeRow = shown instanceof ShelfWrapper w ? w.value() : shown;
            var proto = new ProtoMessage(bytes(nativeRow));
            assertEquals(A, PlaylistShelfBinding.boundEntry(shown).video());
            assertEquals(2, proto.varintField(20)); assertEquals(2, proto.varintField(13));
            assertArrayEquals(disabled, proto.messageField(5).serializedBytes());
            var items = proto.messagePath(9, 66439850).repeatedMessageField(1);
            assertEquals(1, items.size());
            assertEquals(A, items.get(0).messageField(66441155).stringField(536870903));
            assertSame(shown, prepare(shown, "PLcollaborative"));
            Settings.MANUAL_MUSIC_REPLACEMENT.save(false);
            Object restored = prepare(shown, "PLcollaborative");
            assertArrayEquals(original, bytes(restored instanceof ShelfWrapper w ? w.value() : restored));
            Settings.MANUAL_MUSIC_REPLACEMENT.save(true);
        }
        byte[] unknown = PlaylistDisplay.path(original, ignored -> new byte[0], 9, 66439850);
        Object untouched = row(unknown);
        assertSame(untouched, prepare(untouched, "PLcollaborative"));
        assertNull(PlaylistShelfBinding.boundEntry(untouched));
    }

    @Test public void settingsBackupRestoresAfterStorageAndCachesAreCleared() throws Exception {
        byte[] episode=PlaylistDisplay.path(renderer(C),menu -> f(1,f(77258115,f(3,
                f(163162354,app.morphe.extension.music.shared.QueueAddEndpoints.videoAtEnd(C))))),19,66439850);
        assertTrue(ReplacementMappings.put(A,B,renderer(B)));assertTrue(ReplacementMappings.put(B,C,episode));
        String exported=Setting.exportToJson(null);assertTrue(exported.contains("music_replacement_backup"));
        Utils.getContext().getSharedPreferences("morphe_music_song_replacements",Context.MODE_PRIVATE).edit().clear().apply();
        ((Map<?,?>)field(ReplacementMappings.class,"selections").get(null)).clear();field(ReplacementMappings.class,"preferences").set(null,null);
        Settings.MANUAL_MUSIC_REPLACEMENT.save(false);assertNull(ReplacementMappings.target(A));
        Setting.importFromJSON(null,exported);
        assertEquals(B,ReplacementMappings.target(A));assertEquals(C,ReplacementMappings.target(B));
        assertArrayEquals(renderer(B),ReplacementMappings.selection(A).renderer());
        assertArrayEquals(episode,ReplacementMappings.selection(B).renderer());
        Object shown=prepare(row(unavailable(A,"PLtest","one")),"PLtest");assertEquals("Title "+B,new ProtoMessage(bytes(shown)).messagePath(3,1).stringField(1));
        long version=ReplacementMappings.version;Setting.importFromJSON(null,exported);assertEquals(version,ReplacementMappings.version);
        Setting.importFromJSON(null,"{}");assertEquals(B,ReplacementMappings.target(A));
    }
    @Test public void malformedImportIsAtomicAndLegacyBackupRetainsRenderer() throws Exception {
        var legacy=new JSONObject().put("version",1).put("songs",new JSONObject().put(A,new JSONObject().put("target",B)
                .put("renderer",Base64.getEncoder().encodeToString(renderer(B)))));
        ReplacementMappings.restore(legacy);assertEquals(B,ReplacementMappings.target(A));
        var invalid=new JSONObject().put("version",2).put("replacements",new JSONObject()
                .put(B,Base64.getEncoder().encodeToString(renderer(C))).put("invalid","?"));
        assertThrows(org.json.JSONException.class,()->ReplacementMappings.restore(invalid));
        assertEquals(B,ReplacementMappings.target(A));assertNull(ReplacementMappings.target(B));
    }
    @Test public void unmappedPayloadCacheInvalidatesOnSaveEditAndRestore() {
        byte[] original=join(t(10,A),f(7,watch(A,"PLtest","one")));
        Object unchanged=payload(original);
        assertSame(unchanged,QueueOrigin.prepare(unchanged));
        assertSame(unchanged,QueueOrigin.prepare(unchanged));
        assertTrue(ReplacementMappings.put(A,B,renderer(B)));
        Object replaced=QueueOrigin.prepare(unchanged);
        assertEquals(B,QueueOrigin.renderer(bytes(replaced)).stringField(10));
        assertSame(replaced,QueueOrigin.prepare(replaced));
        assertTrue(ReplacementMappings.put(A,C,renderer(C)));
        replaced=QueueOrigin.prepare(replaced);
        assertEquals(C,QueueOrigin.renderer(bytes(replaced)).stringField(10));
        ReplacementMappings.remove(A);
        assertArrayEquals(original,bytes(QueueOrigin.prepare(replaced)));
    }

    @Test public void nativeUnavailableOccurrenceIsPreparedBeforeFilteringAndSurvivesRestart() throws Exception {
        String occurrence="native-queue-slot";
        String key=OccurrenceReplacement.key("PLtest",occurrence);
        assertTrue(ReplacementMappings.put(key,B,renderer(B)));
        byte[] original=join(t(26,occurrence),f(7,f(76623563,t(1,"Unavailable"))));
        Object placeholder=payload(original);
        assertSame(placeholder,QueueOrigin.prepare(placeholder));
        ManualSongReplacementPatch.begin("PLtest",occurrence,"");
        Object unrelated=payload(join(renderer(C),t(26,occurrence)));
        assertSame(unrelated,QueueOrigin.prepare(unrelated));
        Object replaced=QueueOrigin.prepare(placeholder);
        assertEquals(B,QueueOrigin.renderer(bytes(replaced)).stringField(10));
        assertEquals(occurrence,OccurrenceReplacement.commandSource(QueueOrigin.renderer(bytes(replaced))
                .messageField(7).serializedBytes()).occurrence());
        field(ManualSongReplacementPatch.class,"session").set(null,null);
        assertTrue(ReplacementMappings.put(OccurrenceReplacement.key("PLother",occurrence),C,renderer(C)));
        ManualSongReplacementPatch.begin("PLother",occurrence,"");
        Object restored=payload(bytes(replaced));
        assertSame(restored,QueueOrigin.prepare(restored));
        assertEquals(B,QueueOrigin.renderer(bytes(restored)).stringField(10));
        Settings.MANUAL_MUSIC_REPLACEMENT.save(false);
        assertArrayEquals(original,bytes(QueueOrigin.prepare(restored)));
    }

    @Test public void likedShelfRegistrationRetainsUnsupportedNativeRow() throws Exception {
        // A valid unknown protobuf group, accepted by native generated messages.
        // Our bounded row reader deliberately rejects groups.
        assertThrows(IllegalArgumentException.class,()->PlaylistShelfBinding.entry(new byte[]{11,12},"VLLM"));
        Object original=row(new byte[]{11,12});
        var values=new ArrayList<Object>(List.of(original));
        var owner=new PlaylistShelfBinding.Owner() {
            public String patch_shelfPlaylist(){return "LM";}
            public List<Object> patch_shelfSources(){return values;}
            public List<Object> patch_shelfItems(){return values;}
            public void patch_updateShelf(int index,Object value){fail("Unsupported row must stay native");}
        };
        PlaylistShelfBinding.register(owner);
        assertSame(original,values.get(0));
        ((Map<?,?>)field(PlaylistShelfBinding.class,"owners").get(null)).remove(owner);
    }

    @Test public void nativeRebindUsesRenderedTargetInsteadOfTaggedUnavailableSource() {
        String occurrence="recycled-native-row";
        byte[] original=join(f(3,text("Unavailable source")),f(12,t(1,occurrence)),
                f(17,f(178386532,new byte[0])),new byte[]{(byte)160,1,2});
        Object source=row(original);
        Object menu=prepare(source,"PLtest");
        String key=OccurrenceReplacement.key("PLtest",occurrence);
        assertTrue(ReplacementMappings.put(key,B,renderer(B)));
        Object target=prepare(menu,"PLtest");
        assertSame(target,PlaylistShelfBinding.bindKnown(source));
        assertEquals(0,new ProtoMessage(bytes(PlaylistShelfBinding.bindKnown(source))).varintField(20));
        assertTrue(new ProtoMessage(bytes(target)).repeatedMessageField(17).isEmpty());
        ReplacementMappings.remove(key);
        Object restored=PlaylistShelfBinding.bindKnown(target);
        assertEquals(2,new ProtoMessage(bytes(restored)).varintField(20));
        assertFalse(new ProtoMessage(bytes(restored)).repeatedMessageField(17).isEmpty());
        Object unrelated=row(original);
        assertSame(unrelated,PlaylistShelfBinding.bindKnown(unrelated));
    }

    static Object payload(byte[] bytes) {
        Object[] state={null};
        return Proxy.newProxyInstance(UnavailableReplacementTest.class.getClassLoader(),
                new Class<?>[]{QueueOrigin.Payload.class,MessageLite.class},(p,m,a)->switch(m.getName()) {
                    case "toByteArray" -> bytes;
                    case "patch_queueOriginState" -> { if(a!=null&&a.length==1){state[0]=a[0];yield null;}yield state[0]; }
                    case "patch_parseQueuePayload" -> payload((byte[])a[0]);
                    default -> throw new UnsupportedOperationException(m.getName());
                });
    }
    @Test public void unavailableQueuePayloadIsPlayableBeforeNativeEligibilityAndRestoresExactly() {
        assertTrue(ReplacementMappings.put(A,B,renderer(B)));
        byte[] original=t(10,A);
        Object source=payload(original),first=QueueOrigin.prepare(source),second=QueueOrigin.prepare(payload(original));
        assertEquals(B,QueueOrigin.renderer(bytes(first)).stringField(10));assertNotSame(first,second);
        Settings.MANUAL_MUSIC_REPLACEMENT.save(false);
        assertArrayEquals(original,bytes(QueueOrigin.prepare(first)));
    }

    static final class Descriptor implements ReplacementPlayback.Descriptor {
        byte[] command;
        final byte[] progress, target;
        Object origin;
        Descriptor(byte[] command,byte[] progress,byte[] target) {
            this.command=command; this.progress=progress; this.target=target;
        }
        byte[] command(){return command;}
        byte[] progress(){return progress;}
        byte[] target(){return target;}
        public Object patch_manualQueueOrigin(){return origin == null ? this : origin;}
        public void patch_manualSetQueueOrigin(Object source,byte[] command){origin=source;this.command=command;}
        public Object patch_manualPlaylistOrigin(byte[] watch){return new Descriptor(f(48687757,watch),f(48687757,watch),watch);}
        public byte[] patch_manualOriginalCommand(){return command;}
        public byte[] patch_manualWatchCommand(){return progress;}
        public Object patch_manualPlayback(byte[] watch){return new Descriptor(command,f(48687757,watch),watch);}
    }
    @Test public void nextUsesSourcePlaylistAndQueueCommandsRetainOccurrence() {
        assertTrue(ReplacementMappings.put(A,B,renderer(B)));
        assertTrue(ReplacementMappings.put(B,C,renderer(C)));
        boolean crossfade = Settings.CROSSFADE_ENABLED.get();
        try {
            for (boolean enabled : new boolean[]{false,true}) {
                Settings.CROSSFADE_ENABLED.save(enabled);
                for (String occurrence : new String[]{"one", "two"}) {
                    byte[] command = watch(A,"PLtest",occurrence);
                    byte[] original = join(t(10,A),f(7,command));
                    Object replaced = QueueOrigin.prepare(payload(original));
                    byte[] queue = bytes(replaced);
                    assertEquals(B,QueueOrigin.renderer(queue).stringField(10));
                    assertArrayEquals(command,QueueOrigin.renderer(queue).messageField(7).serializedBytes());
                    assertSame(replaced,QueueOrigin.prepare(replaced));
                    // Upgrade a persisted payload from before origin commands were retained.
                    byte[] old = f(500000044,join(f(1,original),t(2,B)));
                    Object restoredQueue = QueueOrigin.prepare(payload(join(renderer(B),old)));
                    assertArrayEquals(command,QueueOrigin.renderer(bytes(restoredQueue)).messageField(7).serializedBytes());
                    assertSame(restoredQueue,QueueOrigin.prepare(restoredQueue));
                    Descriptor source = new Descriptor(command,command,null);
                    Descriptor media = (Descriptor)ReplacementPlayback.prepare(source);
                    assertEquals(B,new ProtoMessage(media.progress()).messageField(48687757).stringField(1));
                    Descriptor next = (Descriptor)ReplacementPlayback.queueOrigin(media);
                    assertArrayEquals(command,next.progress());
                    assertEquals(occurrence,new ProtoMessage(next.progress()).messageField(48687757).stringField(13));
                    assertSame(source,ReplacementPlayback.queueOrigin(source));
                    Settings.MANUAL_MUSIC_REPLACEMENT.save(false);
                    assertArrayEquals(original,bytes(QueueOrigin.prepare(replaced)));
                    Settings.MANUAL_MUSIC_REPLACEMENT.save(true);
                }
            }
        } finally { Settings.CROSSFADE_ENABLED.save(crossfade); }
    }

    @Test public void persistentVideoChoiceIsRespectedUntilAFreshPlaylistTap() throws Exception {
        assertTrue(ReplacementMappings.put(A,B,renderer(B)));
        byte[] original=join(t(10,A),f(7,watch(A,"PLtest","one")));
        byte[] marked=QueueOrigin.mark(original,original,B,true);
        Object row=Proxy.newProxyInstance(getClass().getClassLoader(),new Class<?>[]{ManualSongReplacementPatch.Row.class},
                (p,m,a)->m.getName().equals("patch_playlistPayload")?payload(marked):null);
        Object queue=Proxy.newProxyInstance(getClass().getClassLoader(),new Class<?>[]{EnableAudioVideoSwitchPatch.QueueAccess.class},
                (p,m,a)->switch(m.getName()) {
                    case "patch_atvLocal" -> true;
                    case "patch_atvItems" -> new Object[]{row};
                    case "patch_atvCurrentIndex" -> 0;
                    case "patch_atvVideoId" -> A;
                    default -> null;
                });
        var ref=field(EnableAudioVideoSwitchPatch.class,"queue");Object old=ref.get(null);
        try {
            ref.set(null,new java.lang.ref.WeakReference<>(queue));
            Descriptor source=new Descriptor(watch(A,"PLtest","one"),watch(A,"PLtest","one"),null);
            assertSame(source,ReplacementPlayback.prepare(source));
            ManualSongReplacementPatch.begin("PLtest","one",A);
            assertNotSame(source,ReplacementPlayback.prepare(source));
        } finally {ref.set(null,old);}
    }

    @Test public void defaultTapRetainsNativePlaylistCommandAndEarlyMediaIsIdempotent() {
        var previous = Settings.PLAYLIST_TRACK_TAP_ACTION.get();
        Settings.PLAYLIST_TRACK_TAP_ACTION.save(PlaylistTrackTapPatch.TapAction.DEFAULT);
        try {
            assertTrue(ReplacementMappings.put(A, B, renderer(B)));
            byte[] watch = new ProtoMessage(watch(A, "PLtest", "one")).messageField(48687757).serializedBytes();
            PlaylistTrackTapPatch.Command command = (PlaylistTrackTapPatch.Command) Proxy.newProxyInstance(
                    getClass().getClassLoader(), new Class<?>[]{PlaylistTrackTapPatch.Command.class}, (p, m, a) -> switch(m.getName()) {
                        case "patch_getWatchEndpoint" -> watch;
                        case "patch_serializeWatchEndpoint" -> watch;
                        default -> throw new AssertionError("DEFAULT must not create a standalone or queue-add command: " + m);
                    });
            assertSame(command, PlaylistTrackTapPatch.overrideCommand(command));
            Descriptor source = new Descriptor(f(48687757, watch), f(48687757, watch), null);
            Descriptor prepared = (Descriptor) ReplacementPlayback.prepare(source);
            assertArrayEquals(source.command(), prepared.command());
            assertEquals(B, new ProtoMessage(prepared.progress()).messageField(48687757).stringField(1));
            assertSame(prepared, ReplacementPlayback.prepare(prepared));
        } finally {
            Settings.PLAYLIST_TRACK_TAP_ACTION.save(previous);
        }
    }

    @Test public void mediaUsesBDirectlyWithoutSourcePlaylistOrChaining() throws Exception {
        assertTrue(ReplacementMappings.put(A,B,renderer(B)));assertTrue(ReplacementMappings.put(B,C,renderer(C)));
        byte[] command=watch(A,"PLtest","one");
        byte[] position=join(new ProtoMessage(command).messageField(48687757).serializedBytes(),new byte[]{61,0,0,40,66});
        Descriptor source=new Descriptor(command,f(48687757,position),null);
        var prepared=(Descriptor)ReplacementPlayback.prepare(source);var watch=new ProtoMessage(prepared.target());
        assertEquals(B,watch.stringField(1));assertEquals("",watch.stringField(2));assertEquals("",watch.stringField(13));
        assertTrue(PlaylistTrackTapPatch.replacementWatchEndpoint(renderer(B)).length<prepared.target().length);
        assertSame(prepared,ReplacementPlayback.prepare(prepared));assertArrayEquals(command,source.command());
        Settings.MANUAL_MUSIC_REPLACEMENT.save(false);assertSame(source,ReplacementPlayback.prepare(source));
    }

    record ShelfWrapper(Object value) implements PlaylistShelfBinding.Wrapper {
        public Object patch_shelfRow() { return value; }
        public Object patch_wrapShelf(Object row) { return new ShelfWrapper(row); }
    }

    @Test public void unavailableCollaborativeRowsKeepNativeMenuShellAndDisabledState() {
        byte[] header = f(8, t(1, "native unavailable header"));
        byte[] wrapper = join(f(66439850, header), f(900001, t(1, "native menu context")));
        byte[] collaborators = f(19, t(1, "native vote and author section"));
        byte[] original = join(unavailable(A, "PLcollaborative", "one"), f(9, wrapper), collaborators);
        for (boolean wrapped : new boolean[]{false, true}) {
            Object source = row(original);
            Object shown = prepare(wrapped ? new ShelfWrapper(source) : source, "PLcollaborative");
            Object nativeRow = shown instanceof ShelfWrapper item ? item.value() : shown;
            var proto = new ProtoMessage(bytes(nativeRow));
            assertEquals(2, proto.varintField(20));
            assertEquals(2, proto.varintField(13));
            assertTrue(proto.messageField(5).isEmpty());
            assertEquals(1, proto.messagePath(9, 66439850).repeatedMessageField(1).size());
            assertArrayEquals(header, PlaylistDisplay.without(proto.messagePath(9, 66439850).serializedBytes(), 1));
            assertArrayEquals(new ProtoMessage(wrapper).messageField(900001).serializedBytes(),
                    proto.messagePath(9, 900001).serializedBytes());
            assertArrayEquals(PlaylistDisplay.without(original, 9, 13), PlaylistDisplay.without(bytes(nativeRow), 9, 13));
            assertSame(shown, prepare(shown, "PLcollaborative"));
        }
    }

    @Test public void unavailableCollaborativeBatchUpdatesBothNativeAdaptersAndRestoresSources() {
        byte[] header = f(9, f(66439850, f(8, t(1, "native header"))));
        byte[] first = join(unavailable(A, "PLcollaborative", "one"), header);
        byte[] second = join(unavailable(A, "PLcollaborative", "two"), header);
        var rows = new ArrayList<Object>(List.of(row(first), new ShelfWrapper(row(second))));
        PlaylistShelfBinding.batch(rows, "PLcollaborative");
        assertTrue(ReplacementMappings.put(A, B, renderer(B)));
        PlaylistShelfBinding.batch(rows, "PLcollaborative");
        for (int i = 0; i < rows.size(); i++) {
            Object nativeRow = rows.get(i) instanceof ShelfWrapper wrapped ? wrapped.value() : rows.get(i);
            var proto = new ProtoMessage(bytes(nativeRow));
            assertEquals(0, proto.varintField(20));
            assertEquals("Title " + B, proto.messagePath(3, 1).stringField(1));
            assertEquals(i == 0 ? "one" : "two", proto.messagePath(5, 48687757).stringField(13));
            assertEquals(2, proto.messagePath(9, 66439850).repeatedMessageField(1).size());
        }
        ReplacementMappings.remove(A);
        PlaylistShelfBinding.batch(rows, "PLcollaborative");
        for (int i = 0; i < rows.size(); i++) {
            Object nativeRow = rows.get(i) instanceof ShelfWrapper wrapped ? wrapped.value() : rows.get(i);
            var proto = new ProtoMessage(bytes(nativeRow));
            assertEquals(2, proto.varintField(20));
            assertEquals(2, proto.varintField(13));
            assertTrue(proto.messageField(5).isEmpty());
            assertArrayEquals(i == 0 ? first : second, PlaylistShelfBinding.originalBytes(nativeRow));
            assertEquals(1, proto.messagePath(9, 66439850).repeatedMessageField(1).size());
        }
    }


    @Test public void menuFreeResumeRowUsesExistingMappingAndRestoresNativeSource() {
        byte[] progress = java.nio.ByteBuffer.allocate(5).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                .put((byte)61).putFloat(321.5f).array();
        byte[] command = f(48687757, join(t(1, A), t(2, "PLresume"), t(13, "resume-occurrence"), progress));
        byte[] original = join(f(3, text("Original resume song")), f(4, text("Original artist")),
                f(5, command), f(1, f(164480666, f(1, t(1, "https://old/cover")))));
        Object source = row(original);
        assertTrue(ReplacementMappings.put(A, B, renderer(B)));
        Object shown = prepare(source, "PLresume");
        var proto = new ProtoMessage(bytes(shown));
        assertEquals("Title " + B, proto.messagePath(3, 1).stringField(1));
        assertEquals("Artist • 2:03", proto.messagePath(4, 1).stringField(1));
        assertArrayEquals(command, proto.messageField(5).serializedBytes());
        assertTrue(proto.messageField(9).isEmpty());
        Descriptor request = new Descriptor(command, command, null);
        var prepared = (Descriptor) ReplacementPlayback.prepare(request);
        assertEquals(B, new ProtoMessage(prepared.target()).stringField(1));
        assertEquals("resume-occurrence", new ProtoMessage(messageWatch(request.command())).stringField(13));
        assertEquals("", new ProtoMessage(prepared.target()).stringField(2));
        ReplacementMappings.remove(A);
        assertArrayEquals(original, bytes(prepare(shown, "PLresume")));
        assertSame(request, ReplacementPlayback.prepare(request));
    }

    private static byte[] messageWatch(byte[] command) {
        return new ProtoMessage(command).messageField(48687757).serializedBytes();
    }

}
