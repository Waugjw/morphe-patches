package app.morphe.extension.music.patches;

import java.util.*;
import java.lang.ref.WeakReference;

/** 9.50.51 only. Native singles remain owned and validated by YouTube Music. */
public final class HistoryNative {
    private static final List<WeakReference<Object>> groups=new ArrayList<>();
    private static HistoryQueue registered;

    public static synchronized void register(Object identity,Object response) {
        try {
            if(!HistorySync.enabled()) return;
            clear();
            HistorySync.kick();
            HistoryQueue queue=HistorySync.current();
            if(queue==null) {
                Object rows=response.getClass().getField("e").get(response);
                if(rows instanceof Collection && ((Collection<?>)rows).isEmpty())
                    HistoryLog.event("NATIVE_EMPTY local_selection=pending_or_unavailable blocked=no_singles session=unverified");
                else HistoryLog.event("SKIP native_response_before_local_plan_or_ineligible");
                return;
            }
            if(queue.hasTrial()) return;
            if (identity instanceof String) {
                Object active=Class.forName("aach").getMethod("e").invoke(HistoryCheck.provider);
                if (!identity.equals(Class.forName("aacg").getMethod("i").invoke(active))
                        || !queue.account.equals(HistoryAccount.key(active))) { HistoryLog.event("BLOCKED callback_scope_mismatch hmt.g"); return; }
            } else if (!queue.account.equals(HistoryAccount.key(identity))) { HistoryLog.event("BLOCKED callback_scope_mismatch hqo.e"); return; }
            int groups=registerVerified(queue,response);
            if(groups>0) HistoryLog.event("NATIVE_RESPONSE verified_singles");
            if(groups==0) {
                boolean empty=!((Iterable<?>)response.getClass().getField("e").get(response)).iterator().hasNext();
                HistoryLog.event((empty?"NATIVE_EMPTY":"NO_SINGLES")+" local_selected="+!queue.ids().isEmpty()
                        +" blocked=no_native_PPSDST_singles resolver=not_called_by_SD2");
            }
        } catch(Exception ignored) { clear(); HistoryLog.event("BLOCKED native_identity_or_payload_unverified"); }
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

    public static synchronized void match(Object group,Collection<?> entries) {
        try {
            HistoryQueue q=registered;
            if(q==null || q!=HistorySync.current() || entries==null || group==null) return;
            for(WeakReference<Object> ref:groups) if(group==ref.get()) {
                for(Object item:entries) {
                    Object track=item.getClass().getField("c").get(item);
                    if(track!=null) q.match((String)track.getClass().getField("c").get(track),item);
                }
                break;
            }
        } catch(Exception ignored) { HistoryLog.event("BLOCKED native_payload_unreadable"); }
    }

    // hfz.jx, after aavm.a returned. This is NOT a download callback.
    public static void submitted(Object request) { record(request,false); }
    public static void saveFailed(Object request) { record(request,true); }

    private static synchronized void record(Object request,boolean failed) {
        try {
            HistoryQueue q=registered;
            if(q==null || q!=HistorySync.current() || q.hasTrial()) return;
            Class<?> type=request.getClass();
            String playlist=(String)type.getField("c").get(request);
            if(!"PPSDST".equals(playlist)) return;
            Map<String,Object> candidates=new HashMap<>();
            for(Object item:(Iterable<?>)type.getField("f").get(request)) {
                Object track=item.getClass().getField("c").get(item);
                if(track!=null) candidates.put((String)track.getClass().getField("c").get(track),item);
            }
            if(q==HistorySync.current()) {
                if(q.selectOne(candidates,failed)) { if(HistorySync.claim(q)) HistoryTransfer.monitor(q); }
                else HistoryLog.event("BLOCKED PPSDST_no_matching_local_candidate");
            }
        } catch(Exception ignored) { HistoryLog.event("BLOCKED native_payload_unreadable"); }
    }

    static synchronized void clear() { registered=null; groups.clear(); }
}
