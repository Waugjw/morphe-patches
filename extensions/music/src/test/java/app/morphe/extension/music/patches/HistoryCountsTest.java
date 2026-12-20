package app.morphe.extension.music.patches;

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

    @Test public void sectionAndShelfBranches() throws Exception {
        var data = new ByteArrayOutputStream();
        data.write(field(2,field(52047593,field(1,new byte[]{65}))));
        data.write(field(1,field(91303872,field(3,field(52047593,field(1,new byte[]{66}))))));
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
}
