package app.morphe.extension.music.patches;

import java.io.IOException;

final class HistoryCounts {
    private final HistoryIndex index;
    HistoryProfile profile;
    int unsupported;
    int rows, withId, distinct, audio, mv, other, titles, artists, malformed;

    HistoryCounts(HistoryIndex index) { this.index=index; }

    void row(byte[] play, String title, String artist) throws IOException {
        rows++;
        try {
            ProtoMessage watch=new ProtoMessage(play).messageField(48_687_757);
            String id=watch.stringField(1);
            if (!id.matches("[a-zA-Z0-9_-]{11}")) return;
            int type=(int)watch.messagePath(136_656_028,136_657_325).varintField(2);
            int bits=(title!=null && !title.trim().isEmpty()?1:0) | (artist!=null && !artist.isEmpty()?2:0);
            int old=index.put('v',id,bits | (type>=1 && type<=3 ? 4:0));
            if (profile!=null && type==1) profile.heard(id,artist,rows);
            withId++;
            if (old<0) { distinct++; old=0; }
            if ((old&1)==0 && (bits&1)!=0) titles++;
            if ((old&2)==0 && (bits&2)!=0) artists++;
            if ((old&4)==0) {
                if (type==1) audio++;
                if (type==2) mv++;
                if (type==3) other++;
            }
        } catch (IllegalArgumentException ignored) { malformed++; }
    }

    static java.util.Set<String> next(ProtoMessage sections) {
        return next(sections, null);
    }

    // Laqhl.i is repeated field 2. Only Laqhn.c (Laott.e) is verified as next-page.
    static java.util.Set<String> next(ProtoMessage sections, HistoryCounts stats) {
        java.util.Set<String> found = new java.util.LinkedHashSet<>();
        for (ProtoMessage entry : sections.repeatedMessageField(2)) {
            try {
                String cursor = entry.messageField(52_047_593).stringField(1);
                if (cursor.isEmpty() || cursor.length()>16384 || found.size()>=128) throw new IllegalArgumentException("Unknown continuation");
                found.add(cursor);
            } catch (IllegalArgumentException unsupported) {
                if (stats == null) throw unsupported;
                stats.unsupported++;
            }
        }
        return found;
    }

    String summary() {
        return rows+" mục đọc được · "+withId+" lượt có ID · "+distinct+" ID riêng · "+(withId-distinct)
                +" trùng\nAudio "+audio+" · MV "+mv+" · Video khác "+other+" · Chưa rõ "
                +(distinct-audio-mv-other)+"\nCó tên "+titles+" · Có nghệ sĩ "+artists;
    }

    // Only accept a linked subtitle run with an explicit artist page context for this watch ID.
    static java.util.Map<String,String> artists(ProtoMessage sections) {
        java.util.Map<String,String> result = new java.util.HashMap<>();
        for (ProtoMessage section : sections.repeatedMessageField(1)) {
            readArtists(section.messageField(91303872), 2, result);
            readArtists(section.messageField(175617300), 3, result);
        }
        return result;
    }

    private static void readArtists(ProtoMessage shelf, int field, java.util.Map<String,String> result) {
        for (ProtoMessage child : shelf.repeatedMessageField(field)) {
            try {
                ProtoMessage row = child.messageField(161429595);
                String id = row.messagePath(5,48687757).stringField(1);
                if (id.isEmpty()) continue;
                for (ProtoMessage run : row.messageField(4).repeatedMessageField(1)) {
                    ProtoMessage browse = run.messagePath(5,48687626);
                    if (!browse.stringField(2).startsWith("UC")) continue;
                    String metadata = new String(browse.serializedBytes(), java.nio.charset.StandardCharsets.ISO_8859_1);
                    String name = run.stringField(1).trim();
                    if (!name.isEmpty() && metadata.contains("MUSIC_PAGE_TYPE_ARTIST")) {
                        result.put(id,name);
                        break;
                    }
                }
            } catch (IllegalArgumentException ignored) { /* Optional metadata unavailable. */ }
        }
    }
}
