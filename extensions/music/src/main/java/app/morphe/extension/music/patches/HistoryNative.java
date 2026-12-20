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
            registerVerified(queue,response);
        } catch(Exception ignored) { clear(); }
    }

    static synchronized int registerVerified(HistoryQueue queue,Object response) throws Exception {
        clear();
        registered=queue;
        for(Object entry:(Iterable<?>)response.getClass().getField("e").get(response)) {
            Object singles=entry.getClass().getField("c").get(entry);
            if (singles!=null) groups.add(new WeakReference<>(singles));
        }
        queue.response(groups.size());
        return groups.size();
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
                if (queue==HistorySync.current()) {
                    for(Object item:entries) queue.match(ids.get(item),item);
                    return result;
                }
            }
        } catch(Exception ignored) { }
        return entries;
    }

    // hfz.jx, after aavm.a returned. This is NOT a download callback.
    public static void submitted(Object request) { record(request,false); }
    public static void saveFailed(Object request) { record(request,true); }

    private static synchronized void record(Object request,boolean failed) {
        try {
            HistoryQueue q=registered;
            if(q==null || q!=HistorySync.inSession()) return;
            Class<?> type=request.getClass();
            String playlist=(String)type.getField("c").get(request);
            if(!"PPSDST".equals(playlist)) return;
            for(Object item:(Iterable<?>)type.getField("f").get(request)) {
                Object track=item.getClass().getField("c").get(item);
                if(track!=null) q.dispatch(q.account,playlist,(String)track.getClass().getField("c").get(track),item,failed);
            }
            if(!failed) HistoryTransfer.monitor(q);
        } catch(Exception ignored) { }
    }

    static synchronized void clear() { registered=null; groups.clear(); }
}
