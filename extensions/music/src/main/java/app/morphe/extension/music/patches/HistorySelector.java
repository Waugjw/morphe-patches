package app.morphe.extension.music.patches;

import java.util.*;

/** Local candidates only. A watch command never grants offline access. */
final class HistorySelector {
    interface Downloaded { boolean contains(String id) throws Exception; }

    static String mix(byte[] tap) {
        if(tap==null) return null;
        try {
            String id=new ProtoMessage(tap).messageField(48687626).stringField(2);
            return id.matches("VLRD[a-zA-Z0-9_-]{1,128}") ? id : null;
        } catch(IllegalArgumentException invalid) { return null; }
    }

    static String audio(HistoryProfile profile,byte[] play,Map<String,String> artists) {
        if(play==null) return null;
        try {
            ProtoMessage watch=new ProtoMessage(play).messageField(48687757);
            String id=watch.stringField(1);
            if(id.matches("[a-zA-Z0-9_-]{11}") && watch.messagePath(136656028,136657325).varintField(2)==1) {
                profile.recommend(id,artists.get(id));
                return id;
            }
        } catch(IllegalArgumentException invalid) { /* Ignore malformed optional rows. */ }
        return null;
    }

    static HistoryQueue plan(String account,HistoryProfile profile,int limit,Downloaded downloaded) throws Exception {
        List<String> chosen=new ArrayList<>();
        if(limit>0) {
            for(String id:profile.choose(profile.songs.size()+profile.home.size(),Collections.emptySet())) {
                try { if(downloaded.contains(id)) continue; }
                catch(java.util.concurrent.ExecutionException unavailable) { continue; }
                chosen.add(id);
                if(chosen.size()==limit) break;
            }
        }
        return new HistoryQueue(account,chosen);
    }
}
