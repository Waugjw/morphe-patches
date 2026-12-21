package app.morphe.extension.music.patches;

import app.morphe.extension.music.patches.smartdownloads.PrivateTrackJobPolicy;

import org.junit.Test;
import static org.junit.Assert.*;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import com.google.protobuf.CodedOutputStream;

public class HistoryCountsTest {
    static byte[] field(int key, byte[] data) throws Exception {
        var b = new ByteArrayOutputStream();
        var out = CodedOutputStream.newInstance(b);
        out.writeByteArray(key,data);
        out.flush();
        return b.toByteArray();
    }
    static byte[] watch(String id, int type) throws Exception {
        var b = new ByteArrayOutputStream();
        b.write(field(1,id.getBytes(StandardCharsets.UTF_8)));
        b.write(field(136656028,field(136657325,new byte[]{16,(byte)type})));
        return field(48687757,b.toByteArray());
    }
    static java.util.Set<String> next(String value) throws Exception {
        return HistoryCounts.next(new ProtoMessage(value.isEmpty()?new byte[0]:
                field(2,field(52047593,field(1,value.getBytes(StandardCharsets.UTF_8))))));
    }
    static class Mock implements HistoryScan.Source {
        java.util.List<String> requests = new java.util.ArrayList<>();
        java.util.List<Long> delays = new java.util.ArrayList<>();
        int failures;
        boolean cycle, paused, switched;
        public void check() throws InterruptedException {
            if (switched) throw new SecurityException();
            if (paused) throw new InterruptedException();
        }
        public void progress(String s) {}
        public void waitMs(long ms) { delays.add(ms); }
        public HistoryScan.Page fetch(String cursor) throws Exception {
            requests.add(cursor);
            if (cursor.equals("A") && failures-- > 0) throw new java.io.IOException();
            return counts -> {
                if (cursor.isEmpty()) {
                    counts.row(watch("aaaaaaaaaaa",1),"Song","Artist");
                    return next("A");
                }
                if (cursor.equals("A")) {
                    counts.row(watch("aaaaaaaaaaa",1),"Song","Artist");
                    counts.row(watch("bbbbbbbbbbb",2),"MV",null);
                    return next("B");
                }
                counts.row(watch("ccccccccccc",3),"UGC",null);
                counts.row(watch("ddddddddddd",0),"?",null);
                return next(cycle?"A":"");
            };
        }
    }
    static HistoryScan scan() throws Exception {
        return new HistoryScan(new java.io.File(System.getProperty("java.io.tmpdir")));
    }
    @Test public void threePages() throws Exception {
        try(var s=scan()) {
            Mock m=new Mock();
            String report=s.run(m);
            assertEquals(java.util.List.of("","A","B"),m.requests);
            assertEquals(java.util.List.of(1500L,1500L),m.delays);
            assertEquals(3,s.pages);
            assertEquals(5,s.counts.rows);
            assertEquals(HistoryScan.Status.COMPLETE,s.status);
            assertEquals(5,s.counts.withId);
            assertEquals(4,s.counts.distinct);
            assertEquals(1,s.counts.audio);
            assertEquals(1,s.counts.mv);
            assertEquals(1,s.counts.other);
            assertEquals(1,s.counts.artists);
            assertFalse(report.contains("aaaaaaaaaaa"));
            assertTrue(s.finished);
        }
    }
    @Test public void repeatedCursorStops() throws Exception {
        try(var s=scan()) {
            Mock m=new Mock(); m.cycle=true;
            assertTrue(s.run(m).contains("lặp"));
            assertEquals(3,m.requests.size());
            assertEquals(HistoryScan.Status.PARTIAL,s.status);
            assertEquals(1,s.errors);
        }
    }
    @Test public void transientNetworkFailure() throws Exception {
        try(var s=scan()) {
            Mock m=new Mock(); m.failures=2;
            s.run(m);
            assertEquals(java.util.List.of("","A","A","A","B"),m.requests);
            assertEquals(java.util.List.of(1500L,3000L,6000L,1500L),m.delays);
            assertEquals(5,s.counts.rows);
            assertEquals(HistoryScan.Status.COMPLETE,s.status);
            assertEquals(2,s.errors);
        }
    }
    @Test public void resumeAfterNetworkFailure() throws Exception {
        try(var s=scan()) {
            Mock m=new Mock(); m.failures=3;
            assertTrue(s.run(m).contains("tiếp tục"));
            assertFalse(s.finished);
            assertEquals(1,s.pages);
            s.run(m);
            assertEquals(3,s.pages);
            assertEquals(5,s.counts.rows);
            assertEquals(HistoryScan.Status.COMPLETE,s.status);
            assertEquals("A",m.requests.get(4));
        }
    }
    @Test public void pauseAfterOnePage() throws Exception {
        try(var s=scan()) {
            Mock m=new Mock(){public void progress(String msg) { paused=true; }};
            assertThrows(InterruptedException.class,()->s.run(m));
            Mock resume=new Mock();
            s.run(resume);
            assertEquals(java.util.List.of("A","B"),resume.requests);
            assertEquals(4,s.counts.distinct);
        }
    }
    @Test public void changedSessionDropsResponse() throws Exception {
        try(var s=scan()) {
            Mock m=new Mock(){public HistoryScan.Page fetch(String cursor)throws Exception {
                switched=true;return super.fetch(cursor);
            }};
            assertThrows(SecurityException.class,()->s.run(m));
            assertEquals(0,s.counts.rows);
        }
    }
    @Test public void malformedPage() throws Exception {
        try(var s=scan()) {
            Mock m=new Mock(){public HistoryScan.Page fetch(String c){
                return counts -> HistoryCounts.next(new ProtoMessage(new byte[]{18,0}));
            }};
            assertTrue(s.run(m).contains("cấu trúc"));
            assertTrue(s.finished);
        }
    }
    @Test public void metadataAndDeduplication() throws Exception {
        try(var s=scan()) {
            s.counts.row(new byte[]{(byte)128},"","");
            s.counts.row(watch("aaaaaaaaaaa",0),"",null);
            s.counts.row(watch("aaaaaaaaaaa",1),"Song","Artist");
            assertEquals(1,s.counts.malformed);
            assertEquals(1,s.counts.distinct);
            assertEquals(1,s.counts.titles);
            assertEquals(1,s.counts.audio);
        }
    }
    @Test public void manyIds() throws Exception {
        try(var s=scan()) {
            for(int i=0;i<20000;i++) s.counts.row(watch("abcdef"+(10000+i),1),"Song",null);
            for(int i=0;i<20000;i++) s.counts.row(watch("abcdef"+(10000+i),1),"Song",null);
            assertEquals(20000,s.counts.distinct);
            assertEquals(40000,s.counts.withId);
        }
    }

    @Test public void multipleSectionBranches() throws Exception {
        var data = new ByteArrayOutputStream();
        data.write(field(2,field(52047593,field(1,new byte[]{65}))));
        data.write(field(2,field(52047593,field(1,new byte[]{66}))));
        try(var s=scan()) {
            Mock m=new Mock(){public HistoryScan.Page fetch(String c) {
                requests.add(c);
                return counts -> c.isEmpty() ? HistoryCounts.next(new ProtoMessage(data.toByteArray()))
                        : next("");
            }};
            s.run(m);
            assertEquals(java.util.List.of("","A","B"),m.requests);
        }
    }
    @Test public void artistRequiresLinkedArtistContext() throws Exception {
        var browse = new ByteArrayOutputStream();
        browse.write(field(2,"UCexample".getBytes()));
        browse.write(field(3,"MUSIC_PAGE_TYPE_ARTIST".getBytes()));
        var run = new ByteArrayOutputStream();
        run.write(field(1,"Example artist".getBytes()));
        run.write(field(5,field(48687626,browse.toByteArray())));
        var item = new ByteArrayOutputStream();
        item.write(field(5,watch("aaaaaaaaaaa",1)));
        item.write(field(4,field(1,run.toByteArray())));
        var sections = new ProtoMessage(field(1,field(91303872,field(2,field(161429595,item.toByteArray())))));
        assertEquals("Example artist",HistoryCounts.artists(sections).get("aaaaaaaaaaa"));
        assertTrue(HistoryCounts.artists(new ProtoMessage(new byte[0])).isEmpty());
    }

    @Test public void stableScope() throws Exception {
        String key=HistoryAccount.key("a","b","sync",false);
        assertEquals(key,HistoryAccount.key(new String("a"),"b","sync",false));
        assertNotEquals(key,HistoryAccount.key("ab","","sync",false));
        assertNotEquals(key,HistoryAccount.key("a","b","other",false));
        assertNull(HistoryAccount.key("a","b","sync",true));
        assertNull(HistoryAccount.key(null,"b","sync",false));
        assertNull(HistoryAccount.key("a","b","",false));
    }

    @Test public void isolatedSnapshot() throws Exception {
        var p=new HistoryProfile();
        p.pages=7; p.retryAt=128;
        for(int i=0;i<2200;i++) p.heard("a"+(1000000000L+i),"Artist",i);
        p.heard("a1000000000","Artist",3000);
        assertEquals(HistoryProfile.CAP,p.songs.size());
        var key=javax.crypto.KeyGenerator.getInstance("AES").generateKey();
        byte[] bytes=HistoryVault.seal(key,"one",p);
        assertFalse(new String(bytes,StandardCharsets.ISO_8859_1).contains("a1000000000"));
        var restored=HistoryVault.open(key,"one",bytes);
        assertEquals(7,restored.pages);
        assertEquals(128,restored.retryAt);
        assertEquals(2,restored.songs.get("a1000000000").plays);
        assertThrows(javax.crypto.AEADBadTagException.class,()->HistoryVault.open(key,"two",bytes));
        bytes[22]^=1;
        assertThrows(javax.crypto.AEADBadTagException.class,()->HistoryVault.open(key,"one",bytes));
    }

    @Test public void audioProfileAndHome() throws Exception {
        try(var reader=scan()) {
            var p=new HistoryProfile();
            reader.counts.profile=p;
            reader.run(new Mock());
            assertEquals(1,p.songs.size());
            assertEquals(2,p.songs.get("aaaaaaaaaaa").plays);
            p.recommend("unrelated","Unknown");
            p.recommend("linked","Artist");
            p.recommend("linked","Artist");
            p.recommend("skip","Artist");
            assertEquals(java.util.List.of("linked","aaaaaaaaaaa","unrelated"),p.choose(4,java.util.Set.of("skip")));
            assertEquals(1,p.choose(1,java.util.Set.of()).size());
            assertTrue(p.choose(0,java.util.Set.of()).isEmpty());
        }
    }

    @Test public void queueEvidence() {
        var q=new HistoryQueue("x",java.util.List.of("a","b","b","c"));
        assertEquals(3,q.ids().size());
        assertFalse(q.observe("y","a",HistoryQueue.State.COMPLETED));
        assertFalse(q.observe("x","a",HistoryQueue.State.OFFLINE_PLAYABLE));
        assertFalse(q.observe("x","b",HistoryQueue.State.ACCEPTED));
        Object item=new Object();
        q.match("b",item);
        q.dispatch("x","PPSDST","b",item,false);
        assertTrue(q.observe("x","b",HistoryQueue.State.ACCEPTED));
        assertTrue(q.observe("x","b",HistoryQueue.State.DOWNLOADING));
        assertTrue(q.observe("x","b",HistoryQueue.State.FAILED));
        assertFalse(q.observe("x","b",HistoryQueue.State.COMPLETED));
        assertFalse(q.observe("x","a",HistoryQueue.State.COMPLETED));
        assertEquals(0,q.count(HistoryQueue.State.OFFLINE_PLAYABLE));
    }

    @Test public void partialBranchAndUnknown() throws Exception {
        try(var s=scan()) {
            s.run(new Mock(){ public HistoryScan.Page fetch(String c) {
                requests.add(c);
                return counts -> {
                    if(!c.isEmpty()) { counts.row(watch("aaaaaaaaaaa",1),"A",null); return next(""); }
                    var bytes=new ByteArrayOutputStream();
                    bytes.write(field(2,field(44,new byte[]{1})));
                    bytes.write(field(2,field(52047593,field(1,new byte[]{65}))));
                    return HistoryCounts.next(new ProtoMessage(bytes.toByteArray()),counts);
                };
            }});
            assertEquals(HistoryScan.Status.PARTIAL,s.status);
            assertEquals(1,s.counts.unsupported);
            assertEquals(2,s.pages);
            assertEquals(1,s.emptyPages);
        }
    }
    @Test public void nativeCommandRequiresExactCandidateAndScope() {
        var q=new HistoryQueue("active",java.util.List.of("track","other"));
        var payload=new String("native");
        q.response(1);
        q.match("track",payload);
        q.dispatch("other","PPSDST","track",payload,false);
        q.dispatch("active","manual","track",payload,false);
        q.dispatch("active","PPSDST","track",new String("native"),false);
        q.dispatch("active","PPSDST","other",payload,false);
        assertEquals(2,q.count(HistoryQueue.State.QUEUED));
        q.dispatch("active","PPSDST","track",payload,false);
        q.dispatch("active","PPSDST","track",payload,false);
        assertEquals(1,q.count(HistoryQueue.State.DISPATCHED));
        assertEquals(0,q.count(HistoryQueue.State.ACCEPTED));
        assertEquals(0,q.count(HistoryQueue.State.COMPLETED));
        assertTrue(q.observe("active","track",HistoryQueue.State.COMPLETED));
        assertTrue(q.evidence().contains("sau lệnh: 1"));
        assertFalse(q.evidence().contains("track"));
        assertEquals(0,q.count(HistoryQueue.State.OFFLINE_PLAYABLE));
    }

    @Test public void nativeSaveFailureAndPreexistingDownload() {
        var q=new HistoryQueue("x",java.util.List.of("a","b"));
        Object a=new Object(), b=new Object();
        assertFalse(q.observe("x","b",HistoryQueue.State.COMPLETED));
        q.match("a",a);
        q.match("b",b);
        q.dispatch("x","PPSDST","a",a,true);
        q.dispatch("x","PPSDST","b",b,false);
        assertEquals(HistoryQueue.State.FAILED,q.state("a"));
        assertEquals(0,q.count(HistoryQueue.State.DISPATCHED));
        assertTrue(q.evidence().contains("sau lệnh: 0"));
        assertFalse(q.observe("x","a",HistoryQueue.State.COMPLETED));
    }

    public static class NativeResponse {
        public java.util.List<NativeEntry> e=new java.util.ArrayList<>();
    }
    public static class NativeEntry { public Object c=new Object(); }

    @Test public void independentPlanSurvivesEmptySmartResponse() throws Exception {
        try(var reader=scan()) {
            var profile=new HistoryProfile();
            reader.counts.profile=profile;
            reader.run(new Mock());
            var artist=java.util.Map.of("hhhhhhhhhhh","Artist");
            HistorySelector.audio(profile,watch("hhhhhhhhhhh",1),artist);
            HistorySelector.audio(profile,watch("vvvvvvvvvvv",2),artist);
            byte[] mix=field(48687626,field(2,"VLRDexample".getBytes(StandardCharsets.UTF_8)));
            assertEquals("VLRDexample",HistorySelector.mix(mix));
            HistorySelector.audio(profile,watch("mmmmmmmmmmm",1),artist);
            HistorySelector.audio(profile,watch("hhhhhhhhhhh",1),java.util.Map.of());
            var q=HistorySelector.plan("account",profile,3,id->false);
            var expected=java.util.List.of("hhhhhhhhhhh","aaaaaaaaaaa","mmmmmmmmmmm");
            assertEquals(expected,q.ids());
            var response=new NativeResponse();
            response.e.add(new NativeEntry());
            assertEquals(1,HistoryNative.registerVerified(q,response));
            response.e.clear();
            assertEquals(0,HistoryNative.registerVerified(q,response));
            assertEquals(expected,q.ids());
            assertEquals(3,q.count(HistoryQueue.State.QUEUED));
            assertEquals(0,q.count(HistoryQueue.State.DISPATCHED));
            assertEquals(0,q.count(HistoryQueue.State.COMPLETED));
        } finally { HistoryNative.clear(); }
    }

    @Test public void emptyHistoryAndDownloadedBeforeSliderLimit() throws Exception {
        var p=new HistoryProfile();
        for(String id:java.util.List.of("aaaaaaaaaaa","bbbbbbbbbbb","ccccccccccc"))
            HistorySelector.audio(p,watch(id,1),java.util.Map.of());
        var q=HistorySelector.plan("account",p,2,id->id.equals("aaaaaaaaaaa"));
        assertEquals(java.util.List.of("bbbbbbbbbbb","ccccccccccc"),q.ids());
        assertTrue(HistorySelector.plan("account",p,0,id->{throw new AssertionError();}).ids().isEmpty());
        assertTrue(HistorySelector.plan("account",p,2,id->true).ids().isEmpty());
        assertEquals(q.ids(),HistorySelector.plan("account",p,2,id->{
            if(id.equals("aaaaaaaaaaa")) throw new java.util.concurrent.ExecutionException(new java.io.IOException());
            return false;
        }).ids());
        assertNull(HistorySelector.mix(watch("aaaaaaaaaaa",1)));
    }
    @Test public void nativeEvidenceRequired() {
        assertEquals(HistoryOutcome.State.WAITING,HistoryOutcome.classify("TRANSFER_WAITING_IN_QUEUE","TRANSFER_STATE_UNKNOWN",false));
        assertEquals(HistoryOutcome.State.ACCEPTED,HistoryOutcome.classify("TRANSFER_WAITING_IN_QUEUE","TRANSFER_STATE_TRANSFER_IN_QUEUE",false));
        assertEquals(HistoryOutcome.State.DOWNLOADING,HistoryOutcome.classify("TRANSFER_IN_PROGRESS","TRANSFER_STATE_TRANSFERRING",false));
        assertEquals(HistoryOutcome.State.REJECTED,HistoryOutcome.classify("ERROR_POLICY","TRANSFER_STATE_FAILED",false));
        assertEquals(HistoryOutcome.State.FAILED,HistoryOutcome.classify("ERROR_GENERIC","TRANSFER_STATE_FAILED",false));
        assertEquals(HistoryOutcome.State.WAITING,HistoryOutcome.classify("PLAYABLE","TRANSFER_STATE_COMPLETE",false));
        assertEquals(HistoryOutcome.State.WAITING,HistoryOutcome.classify("PLAYABLE","TRANSFER_STATE_UNKNOWN",true));
        assertEquals(HistoryOutcome.State.COMPLETED,HistoryOutcome.classify("PLAYABLE","TRANSFER_STATE_COMPLETE",true));
    }

    @Test public void timeoutNeverInventsServerRejection() {
        var q=new HistoryQueue("one",java.util.List.of("id"));
        var item=new Object();
        q.match("id",item);
        q.dispatch("one","PPSDST","id",item,false);
        q.timeout("one","id");
        assertEquals(HistoryQueue.State.DISPATCHED,q.state("id"));
        q.finishTrial("two","id",HistoryQueue.State.COMPLETED,"PLAYABLE","PRESENT");
        assertEquals(HistoryQueue.State.DISPATCHED,q.state("id"));
        q.finishTrial("one","id",HistoryQueue.State.REJECTED,"ERROR_POLICY","UNVERIFIED");
        assertEquals(HistoryQueue.State.REJECTED,q.state("id"));
        assertFalse(q.observe("one","id",HistoryQueue.State.COMPLETED));
    }

    @Test public void oneTrialFollowsLocalRankingWithoutChangingNativeCollection() {
        var q=new HistoryQueue("x",java.util.List.of("b","a"));
        Object a=new Object(), b=new Object();
        q.match("a",a);
        q.match("b",b);
        var items=new java.util.LinkedHashMap<String,Object>();
        items.put("a",a);
        items.put("b",b);
        assertTrue(q.selectOne(items,false));
        assertFalse(q.selectOne(items,false));
        assertEquals(java.util.List.of("a","b"),new java.util.ArrayList<>(items.keySet()));
        assertEquals(HistoryQueue.State.DISPATCHED,q.state("b"));
        assertEquals(HistoryQueue.State.QUEUED,q.state("a"));
        assertEquals(0,q.count(HistoryQueue.State.COMPLETED));
        assertFalse(q.observe("x","a",HistoryQueue.State.DOWNLOADING));
    }

    @Test public void logLabelsAndReasonDoNotContainHistoryMetadata() {
        var p=new HistoryProfile();
        p.heard("aaaaaaaaaaa","Sensitive Artist",1);
        p.recommend("bbbbbbbbbbb","Sensitive Artist");
        p.mix.add("bbbbbbbbbbb");
        p.choose(2,java.util.Set.of());
        assertEquals("source=Mix reason=artist_affinity",p.selection("bbbbbbbbbbb"));
        assertEquals("source=History reason=recency",p.selection("aaaaaaaaaaa"));
        assertEquals("ab*******jk",HistoryLog.mask("abcdefghijk"));
        assertEquals("hidden",HistoryLog.mask("session@example.invalid"));
        assertEquals("UNKNOWN",HistoryLog.code("ERROR_POLICY cookie=secret"));
    }
    @Test public void nativeResponseDoesNotDispatchLocalRecommendation() throws Exception {
        var plan=new HistoryQueue("active",java.util.List.of("id"));
        assertEquals("WAIT no_verified_native_response",plan.waitReason());
        try {
            HistoryNative.registerVerified(plan,new NativeResponse());
            assertEquals(HistoryQueue.State.QUEUED,plan.state("id"));
            assertEquals(0,plan.count(HistoryQueue.State.DISPATCHED));
            assertEquals(0,plan.count(HistoryQueue.State.REJECTED));
        } finally {
            HistoryNative.clear();
        }
    }
    @Test public void smartDownloadCollectionIsAccountScopedAndDeduplicated() throws Exception {
        var directory = java.nio.file.Files.createTempDirectory("sd2-index");
        String first = "a".repeat(64);
        String second = "b".repeat(64);
        try {
            assertTrue(HistoryCollection.read(directory.toFile(), first).isEmpty());
            HistoryCollection.add(directory.toFile(), first, "abcdefghijk");
            HistoryCollection.add(directory.toFile(), first, "abcdefghijk");
            HistoryCollection.add(directory.toFile(), first, "../invalid");
            HistoryCollection.add(directory.toFile(), first, "12345678901");
            assertEquals(java.util.List.of("abcdefghijk", "12345678901"),
                    HistoryCollection.read(directory.toFile(), first));
            assertTrue(HistoryCollection.read(directory.toFile(), second).isEmpty());
        } finally {
            java.nio.file.Files.deleteIfExists(directory.resolve("morphe-sd2-downloads-" + first));
            java.nio.file.Files.delete(directory);
        }
    }
    @Test public void downloadLabelsUseLocalMetadataOrReadableFallback() {
        assertEquals("Track · Artist",HistoryCollection.label(" Track "," Artist ",1));
        assertEquals("Track",HistoryCollection.label("Track",null,1));
        assertEquals("Bài tải xuống 2",HistoryCollection.label("  ",null,2));
    }
    @Test public void collectionPlayAndShufflePreserveExactlyTheVisibleTracks() {
        var rows=java.util.List.of("a","b","a","c");
        var ordered=HistoryCollection.playbackOrder(rows,false,new java.util.Random(1));
        var shuffled=HistoryCollection.playbackOrder(rows,true,new java.util.Random(1));
        assertEquals(java.util.List.of("a","b","c"),ordered);
        assertEquals(3,shuffled.size());
        assertEquals(new java.util.HashSet<>(ordered),new java.util.HashSet<>(shuffled));
        assertEquals(java.util.List.of("a","b","a","c"),rows);
    }

    @Test public void removingAnIndexEntryLeavesOtherAccountsAndFilesAlone() throws Exception {
        var folder=java.nio.file.Files.createTempDirectory("sd2-remove");
        var audio=folder.resolve("downloaded.audio");
        String first="a".repeat(64), second="b".repeat(64), id="abcdefghijk";
        try {
            java.nio.file.Files.writeString(audio,"fixture");
            HistoryCollection.add(folder.toFile(),first,id);
            HistoryCollection.add(folder.toFile(),second,id);
            HistoryCollection.remove(folder.toFile(),first,id);
            assertTrue(HistoryCollection.read(folder.toFile(),first).isEmpty());
            assertEquals(java.util.List.of(id),HistoryCollection.read(folder.toFile(),second));
            assertEquals("fixture",java.nio.file.Files.readString(audio));
        } finally {
            java.nio.file.Files.deleteIfExists(audio);
            java.nio.file.Files.deleteIfExists(folder.resolve("morphe-sd2-downloads-"+first));
            java.nio.file.Files.deleteIfExists(folder.resolve("morphe-sd2-downloads-"+second));
            java.nio.file.Files.delete(folder);
        }
    }
    @Test public void scheduledAudioWaitsForColdAccountAndStopsWhenAccountChanges() {
        var run=PrivateTrackJobPolicy.Decision.RUN;
        var wait=PrivateTrackJobPolicy.Decision.WAIT;
        var stop=PrivateTrackJobPolicy.Decision.STOP;
        assertEquals(wait,PrivateTrackJobPolicy.check(0,"a",null,-1));
        assertEquals(wait,PrivateTrackJobPolicy.check(0,"a","a",-1));
        assertEquals(run,PrivateTrackJobPolicy.check(0,"a","a",1));
        assertEquals(stop,PrivateTrackJobPolicy.check(0,"a","b",1));
        assertEquals(stop,PrivateTrackJobPolicy.check(0,"a","a",0));
        assertEquals(stop,PrivateTrackJobPolicy.check(43200000,"a",null,-1));
    }

    @Test public void durableAudioJobRejectsCredentialedOrParameterizedSources() {
        assertEquals("https://example.com/audio.ogg",
                PrivateTrackJobPolicy.source("https://example.com/audio.ogg").toString());
        for(String value:java.util.List.of("http://example.com/audio.ogg","https://me@example.com/audio.ogg",
                "https://example.com/audio.ogg?key=example","https://example.com/audio.ogg#section")) {
            assertThrows(IllegalArgumentException.class,
                    ()->PrivateTrackJobPolicy.source(value));
        }
    }
    @Test public void manualProbeDistinguishesOriginalAddFromUpsellAndRemove() throws Exception {
        byte[] id=field(1,"abcdefghijk".getBytes(StandardCharsets.UTF_8));
        var payload=new ByteArrayOutputStream();
        payload.write(id);
        payload.write(new byte[]{16,1});
        payload.write(field(4,field(60572968,new byte[]{8,1})));
        var add=HistoryManualCommand.classify(field(73080600,payload.toByteArray()));
        assertEquals("ADD",add.kind);
        assertEquals("abcdefghijk",add.id);
        assertEquals("TRUE",add.offlineable);
        payload.reset();
        payload.write(id);
        payload.write(new byte[]{16,2});
        assertNull(HistoryManualCommand.classify(field(73080600,payload.toByteArray())));
        var upsell=HistoryManualCommand.classify(field(133724106,id));
        assertEquals("UPSELL",upsell.kind);
        assertEquals("ABSENT",upsell.offlineable);
        assertNull(HistoryManualCommand.classify(new byte[]{127}));
    }
}
