package app.morphe.extension.music.patches;

import android.os.Handler;
import android.os.Looper;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import app.morphe.extension.music.patches.downloads.InAppDownloadState;
import app.morphe.extension.music.patches.downloads.InAppDownloadState.TrackStore;
import app.morphe.extension.music.patches.smartdownloads.SmartDownloadsManager;
import app.morphe.extension.music.patches.HistoryOutcome.State;

/** One trial per process. The 2.0 path observes only Google's own PPSDST request. */
public final class HistoryTransfer {
    private static final ScheduledExecutorService worker=Executors.newSingleThreadScheduledExecutor();
    private static final AtomicBoolean claimed=new AtomicBoolean();
    public static boolean busy() { return claimed.get(); }
    private static final ThreadLocal<Boolean> original=new ThreadLocal<>();
    public static boolean originalOnly() { return Boolean.TRUE.equals(original.get()); }
    private final String account,id;
    private final TrackStore tracks;
    private final SmartDownloadsManager manager;
    private final HistoryQueue queue;
    private volatile State state=State.WAITING;

    private HistoryTransfer(String key,String video,SmartDownloadsManager owner,HistoryQueue q) {
        account=key; id=video; manager=owner; queue=q; tracks=HistorySync.store;
    }
    private boolean valid() throws Exception {
        return tracks!=null && tracks==HistorySync.store && account!=null
                && account.equals(HistoryCheck.active(HistoryCheck.provider))
                && (manager!=null ? manager.trialEnabled() : HistorySync.inSession()==queue);
    }
    static void monitor(HistoryQueue q) {
        for(String video:q.ids()) if(q.state(video)==HistoryQueue.State.SUBMITTED) {
            if(claimed.compareAndSet(false,true)) {
                HistoryTransfer trial=new HistoryTransfer(q.account,video,null,q);
                trial.state=State.DISPATCHED;
                worker.execute(()->trial.poll(0));
            }
            return;
        }
    }
    public static void start(SmartDownloadsManager manager,String id) {
        if(!claimed.compareAndSet(false,true)) return;
        try {
            String key=HistoryCheck.active(HistoryCheck.provider);
            HistoryTransfer trial=new HistoryTransfer(key,id,manager,null);
            worker.execute(trial::prepare);
        } catch(Exception unavailable) { claimed.set(false); }
    }
    static String nativeName(TrackStore tracks,Object snapshot) throws Exception {
        if(snapshot==null || !"hnx".equals(tracks.getClass().getName())) throw new IllegalStateException();
        Object value=tracks.getClass().getMethod("d",Class.forName("hsm")).invoke(tracks,snapshot);
        if(!(value instanceof Enum) || !"aauc".equals(value.getClass().getName())) throw new IllegalStateException();
        return ((Enum<?>)value).name();
    }
    // hnx.d falls through to WAITING_IN_QUEUE even for a missing transfer.
    // hnx.n(hsm.f()) distinguishes the absent/unknown record from a real transfer.
    private static String transfer(Object snapshot) throws Exception {
        Object optional=Class.forName("hsm").getMethod("f").invoke(snapshot);
        Object raw=Class.forName("hnx").getMethod("n",Class.forName("j$.util.Optional")).invoke(null,optional);
        return ((Enum<?>)raw).name();
    }
    static boolean fresh(TrackStore tracks,Object snapshot) throws Exception {
        return !nativeName(tracks,snapshot).startsWith("ERROR_")
                && "TRANSFER_STATE_UNKNOWN".equals(transfer(snapshot));
    }
    private static String failureReason(Object snapshot,String fallback) {
        try {
            Object optional=Class.forName("hsm").getMethod("f").invoke(snapshot);
            Object transfer=optional.getClass().getMethod("get").invoke(optional);
            Object reason=Class.forName("aril").getMethod("getFailureReason").invoke(transfer);
            if(reason instanceof Enum && "arii".equals(reason.getClass().getName()))
                return fallback+" "+((Enum<?>)reason).name();
        } catch(Exception missing) { /* Preserve the native status alone. */ }
        return fallback;
    }

    // Same read-only singles index as both hfz.jx handlers. No writes or entitlement changes.
    private String singlesIndex() {
        try {
            if(!valid()) return "UNVERIFIED";
            var field=tracks.getClass().getDeclaredField("d");
            field.setAccessible(true);
            Object library=field.get(tracks);
            Object key=Class.forName("gwt").getMethod("j").invoke(null);
            Future<?> result=(Future<?>)Class.forName("hov").getMethod("a",String.class).invoke(library,key);
            Object optional=result.get(4,TimeUnit.SECONDS);
            Object entity=optional.getClass().getMethod("get").invoke(optional);
            Object keys=Class.forName("aofn").getMethod("l").invoke(entity);
            var decode=Class.forName("wip").getMethod("h",String.class);
            for(Object item:(Iterable<?>)keys)
                if(id.equals(decode.invoke(null,item))) return "PRESENT";
            return "ABSENT";
        } catch(Exception unavailable) { return "UNVERIFIED"; }
    }

    private Object read() throws Exception {
        if(!valid()) throw new SecurityException();
        var future=tracks.patch_readTrackState(id);
        try {
            Object value=future.get(5,TimeUnit.SECONDS);
            if(!valid()) throw new SecurityException();
            return value;
        } finally { if(!future.isDone()) future.cancel(true); }
    }
    private void prepare() {
        try {
            if(!valid() || !manager.makeRoomForNewTrack()) { claimed.set(false); return; }
            byte[] command=HistoryCheck.originalAdd(HistorySync.context,account,id);
            if(command==null) { finish(State.FAILED,"NO_VERIFIED_ADD"); claimed.set(false); return; }
            Object snapshot=read();
            if(tracks.patch_isDownloadComplete(snapshot) || !fresh(tracks,snapshot)) { claimed.set(false); return; }
            var endpoint=InAppDownloadState.getEndpointResolver();
            if(endpoint==null) { finish(State.FAILED,"NO_RESOLVER"); claimed.set(false); return; }
            if(!new Handler(Looper.getMainLooper()).post(()->{
                try {
                    if(!valid() || !app.morphe.extension.music.patches.smartdownloads.NativeConditions.allow(HistorySync.context) || endpoint!=InAppDownloadState.getEndpointResolver()) { claimed.set(false); return; }
                    original.set(true);
                    try { state=HistoryOutcome.dispatch(()->endpoint.patch_resolveCommand(command)); }
                    finally { original.remove(); }
                    if(state!=State.DISPATCHED) { worker.execute(()->finish(State.FAILED,"RESOLVER_ERROR")); return; }
                    worker.schedule(()->poll(0),1,TimeUnit.SECONDS);
                } catch(Exception failure) { worker.execute(()->finish(State.FAILED,"RESOLVER_ERROR")); }
            })) finish(State.FAILED,"MAIN_QUEUE_CLOSED");
        } catch(Exception failure) { finish(State.FAILED,"PREFLIGHT_UNAVAILABLE"); }
    }
    private void poll(int step) {
        try {
            Object snapshot=read();
            String name=nativeName(tracks,snapshot);
            State update=HistoryOutcome.classify(name,transfer(snapshot),tracks.patch_isDownloadComplete(snapshot));
            if(update==State.COMPLETED || update==State.REJECTED || update==State.FAILED) {
                finish(update,update==State.COMPLETED ? name : failureReason(snapshot,name));
                return;
            }
            if((update==State.ACCEPTED || update==State.DOWNLOADING) && update.ordinal()>state.ordinal()) {
                state=update;
                if(queue!=null) queue.observe(account,id,HistoryQueue.State.valueOf(update.name()));
                else if(update==State.DOWNLOADING) manager.onTrackDownloadStarted(id);
            }
        } catch(SecurityException changed) { return; }
        catch(Exception unavailable) { /* Bounded observation retry. Never resend an uncertain ADD. */ }
        if(step>=29) {
            if(queue==null) finish(State.FAILED,"OBSERVATION_TIMEOUT");
            else queue.timeout(account,id);
            return;
        }
        worker.schedule(()->poll(step+1),5,TimeUnit.SECONDS);
    }
    private void finish(State result,String reason) {
        try {
            if(!valid()) return;
            state=result;
            if(queue!=null) {
                String index=result==State.COMPLETED ? singlesIndex() : "UNVERIFIED";
                if(valid()) queue.finishTrial(account,id,HistoryQueue.State.valueOf(result.name()),reason,index);
            }
            else if(result==State.COMPLETED) manager.onTrackDownloadVerified(id);
            else manager.onTrackDownloadFailed(id,result.name()+" "+reason);
        } catch(Exception changed) { /* Do not write into another session. */ }
    }
}
