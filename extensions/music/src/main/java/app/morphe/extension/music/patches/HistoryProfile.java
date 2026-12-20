package app.morphe.extension.music.patches;

import java.io.*;
import java.util.*;

/** Retain the most recent part of the feed. Positions are not timestamps. */
final class HistoryProfile {
    static final int CAP = 2048;
    static final class Song {
        int plays, first;
        String artist = "";
    }
    final Map<String,Song> songs = new LinkedHashMap<>();
    final Map<String,Integer> weights = new HashMap<>();
    final Map<String,String> home = new LinkedHashMap<>();
    final Set<String> mix=new HashSet<>();
    String selection(String id) {
        Song song=songs.get(id);
        boolean feed=home.containsKey(id);
        String source=feed ? (mix.contains(id)?"Mix":"Home") : "History";
        if(song!=null && feed) source="History+"+source;
        String reason=song!=null ? (song.plays>1?"repeat_and_recency":"recency")
                : (weights.containsKey(home.get(id))?"artist_affinity":"new_in_local_profile");
        return "source="+source+" reason="+reason;
    }
    int pages;
    long retryAt;

    void heard(String id, String artist, int position) {
        Song song=songs.get(id);
        if (song==null) {
            if (songs.size()>=CAP) return;
            song=new Song();
            song.first=position;
            songs.put(id,song);
        }
        song.plays++;
        if (artist!=null && !artist.isEmpty() && artist.length()<=64) song.artist=artist;
    }

    void recommend(String id, String artist) {
        if (home.size()>=CAP && !home.containsKey(id)) return;
        if(artist!=null && !artist.isEmpty() && artist.length()<=64) home.put(id,artist);
        else home.putIfAbsent(id,"");
    }

    List<String> choose(int slots, Set<String> skip) {
        if (slots<=0) return Collections.emptyList();
        weights.clear();
        for (Song song:songs.values()) if (!song.artist.isEmpty())
            weights.merge(song.artist, song.plays, Integer::sum);
        List<String> old=new ArrayList<>(), fresh=new ArrayList<>();
        for (String id:home.keySet()) {
            if (skip.contains(id)) continue;
            (songs.containsKey(id)?old:fresh).add(id);
        }
        for (String id:songs.keySet()) if (!home.containsKey(id) && !skip.contains(id)) old.add(id);
        fresh.sort((a,b)->Integer.compare(weights.getOrDefault(home.get(b),0),weights.getOrDefault(home.get(a),0)));
        old.sort((a,b)->Double.compare(score(songs.get(b)),score(songs.get(a))));
        List<String> result=new ArrayList<>();
        for (int i=0; result.size()<slots && (i<fresh.size() || i<old.size()); i++) {
            if (i<fresh.size()) result.add(fresh.get(i));
            if (i<old.size() && result.size()<slots) result.add(old.get(i));
        }
        return result;
    }

    private double score(Song s) {
        return Math.log1p(s.plays)+1.0/(1+s.first/20.0)+0.25*Math.log1p(weights.getOrDefault(s.artist,0));
    }

    void write(DataOutput out) throws IOException {
        out.writeInt(pages);
        out.writeLong(retryAt);
        out.writeInt(songs.size());
        for (Map.Entry<String,Song> e:songs.entrySet()) {
            Song s=e.getValue();
            out.writeUTF(e.getKey()); out.writeUTF(s.artist); out.writeInt(s.plays); out.writeInt(s.first);
        }
    }

    static HistoryProfile read(DataInput in) throws IOException {
        HistoryProfile p=new HistoryProfile();
        p.pages=in.readInt();
        p.retryAt=in.readLong();
        int size=in.readInt();
        if (size<0 || size>CAP) throw new IOException();
        for(int i=0;i<size;i++) {
            String id=in.readUTF(), artist=in.readUTF();
            int count=in.readInt(), pos=in.readInt();
            if (!id.matches("[a-zA-Z0-9_-]{11}") || artist.length()>64 || count<1 || pos<0)
                throw new IOException();
            p.heard(id,artist,pos);
            p.songs.get(id).plays=count;
        }
        return p;
    }
}
