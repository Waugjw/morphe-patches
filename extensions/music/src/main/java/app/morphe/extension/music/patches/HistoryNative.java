package app.morphe.extension.music.patches;

import java.util.*;
import java.lang.ref.WeakReference;

/** 9.50.51 only. Native singles remain owned and validated by YouTube Music. */
public final class HistoryNative {
    private static final List<WeakReference<Object>> groups=new ArrayList<>();
    private static HistoryQueue registered;

    public static synchronized void register(Object identity,Object response) {
        try {
            HistorySync.kick();
            HistoryQueue queue=HistorySync.current();
            if (queue==null) return;
            if (identity instanceof String) {
                Object active=Class.forName("aach").getMethod("e").invoke(HistoryCheck.provider);
                if (!identity.equals(Class.forName("aacg").getMethod("i").invoke(active))
                        || !queue.account.equals(HistoryAccount.key(active))) return;
            } else if (!queue.account.equals(HistoryAccount.key(identity))) return;
            groups.clear();
            registered=queue;
            for(Object entry:(Iterable<?>)response.getClass().getField("e").get(response)) {
                Object singles=entry.getClass().getField("c").get(entry);
                if (singles!=null) groups.add(new WeakReference<>(singles));
            }
        } catch(Exception ignored) { groups.clear(); }
    }

    public static synchronized Collection<?> order(Object group,Collection<?> entries) {
        try {
            HistoryQueue queue=HistorySync.current();
            if(queue==null || registered!=queue || entries==null) return entries;
            for(WeakReference<Object> ref:groups) if(group!=null && group==ref.get()) {
                Map<Object,String> ids=new IdentityHashMap<>();
                for(Object item:entries) {
                    Object track=item.getClass().getField("c").get(item);
                    ids.put(item,(String)track.getClass().getField("c").get(track));
                }
                List<Object> result=queue.order(new ArrayList<Object>(entries),ids::get);
                if (queue==HistorySync.current()) return result;
            }
        } catch(Exception ignored) { }
        return entries;
    }

    static synchronized void clear() { registered=null; groups.clear(); }
}
