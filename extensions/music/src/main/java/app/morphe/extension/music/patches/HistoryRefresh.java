package app.morphe.extension.music.patches;

import java.lang.ref.WeakReference;
import java.util.Collection;
import java.util.concurrent.atomic.AtomicBoolean;

/** 9.50.51 only. Request normal scheduled sync, never submit a synthetic playlist. */
public final class HistoryRefresh {
    private static volatile WeakReference<Object> scheduler=new WeakReference<>(null);
    private final AtomicBoolean used=new AtomicBoolean();

    public static void bind(Object value) {
        scheduler=new WeakReference<>(value);
    }

    public static void controller() {
        if(HistorySync.enabled()) HistoryLog.event("NATIVE_ENTER hmt.d checks_pending");
    }
    public static void serviceResult(int code) {
        if(HistorySync.enabled()) HistoryLog.event(code==0 ? "AUTO_OFFLINE response_received item_not_confirmed"
                : code==1 ? "AUTO_OFFLINE request_failed wqu HTTP_unknown" : "AUTO_OFFLINE result_unknown");
    }
    public static void entity() {
        if(HistorySync.enabled()) HistoryLog.event("NATIVE_ENTER hqo.b action_unverified");
    }

    interface Action { void run() throws Exception; }
    boolean once(HistoryQueue plan,boolean sameSession,boolean empty,Action action) throws Exception {
        if(!sameSession || !empty || plan==null || plan.ids().isEmpty() || plan.hasTrial()
                || plan.hasResponse() || !used.compareAndSet(false,true)) return false;
        action.run();
        return true;
    }

    static boolean emptyIndex(Object... lists) {
        if(lists.length!=3) return false;
        for(Object list:lists) if(!(list instanceof Collection) || !((Collection<?>)list).isEmpty()) return false;
        return true;
    }

    void request(HistoryQueue plan) {
        if(plan==null || plan.ids().isEmpty() || used.get() || plan.hasTrial() || plan.hasResponse()) return;
        Object target=scheduler.get();
        if(target==null) { HistoryLog.event("BLOCKED scheduler_not_bound"); return; }
        try {
            if(plan!=HistorySync.current()) {
                HistoryLog.event("BLOCKED conditions_or_session_changed_before_refresh");
                return;
            }
            Object index=HistoryTransfer.library(HistorySync.boundStore());
            Class<?> library=Class.forName("aofn");
            if(!emptyIndex(library.getMethod("j").invoke(index),library.getMethod("k").invoke(index),
                    library.getMethod("l").invoke(index))) {
                HistoryLog.event("BLOCKED existing_smart_index preserve_existing_tracks");
                used.set(true);
                return;
            }
            Class<?> cls=Class.forName("hmw");
            var field=cls.getDeclaredField("c");
            field.setAccessible(true);
            Object provider=field.get(target);
            Object identity=Class.forName("aach").getMethod("e").invoke(provider);
            if(!plan.account.equals(HistoryAccount.key(identity))) {
                HistoryLog.event("BLOCKED scheduler_identity_mismatch");
                return;
            }
            String sync=(String)Class.forName("aacg").getMethod("i").invoke(identity);
            var schedule=cls.getMethod("c",String.class);
            if(plan!=HistorySync.current() || target!=scheduler.get()) {
                HistoryLog.event("BLOCKED scheduler_or_session_changed");
                return;
            }
            once(plan,true,true,()->{
                if(plan!=HistorySync.current() || !plan.account.equals(HistoryCheck.active(provider))) {
                    HistoryLog.event("BLOCKED account_changed_before_schedule");
                    return;
                }
                HistoryLog.event("REFRESH_REQUEST hmw.c native_scheduler only no_video_id_submitted");
                schedule.invoke(target,sync);
                HistoryLog.event("REFRESH_RETURN scheduler_returned transfer_unconfirmed");
            });
        } catch(java.lang.reflect.InvocationTargetException failure) {
            HistoryLog.event(used.get()?"BLOCKED scheduler_call_failed no_retry":"BLOCKED native_preflight_failed");
        } catch(Exception | LinkageError unavailable) {
            HistoryLog.event("BLOCKED scheduler_or_index_unverified no_write");
        }
    }
}
