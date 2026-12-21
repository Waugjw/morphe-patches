package app.morphe.extension.music.patches;

import java.util.concurrent.*;
import app.morphe.extension.music.patches.downloads.InAppDownloadState.TrackStore;
import app.morphe.extension.music.patches.HistoryOutcome.State;

/** Read-only observer of one original smart singles dispatch. Never calls a resolver. */
final class HistoryTransfer {
    private static final ScheduledExecutorService worker=Executors.newSingleThreadScheduledExecutor();
    // Separate timer: the sync executor can be busy waiting on browse or the track store.
    static void watchdog(Runnable check) {
        worker.schedule(check,15,TimeUnit.SECONDS);
        worker.schedule(check,90,TimeUnit.SECONDS);
    }
    private final String account,id;
    private final TrackStore tracks;
    private final HistoryQueue queue;
    private State state=State.DISPATCHED;

    private HistoryTransfer(HistoryQueue q,String video) {
        account=q.account; id=video; queue=q; tracks=HistorySync.boundStore();
    }
    private boolean valid() throws Exception {
        return tracks!=null && tracks==HistorySync.boundStore() && HistorySync.inSession()==queue;
    }
    static void monitor(HistoryQueue q) {
        for(String video:q.ids()) {
            HistoryQueue.State step=q.state(video);
            if(step!=HistoryQueue.State.DISPATCHED && step!=HistoryQueue.State.FAILED) continue;
            HistoryLog.event("SELECTED id="+HistoryLog.mask(video)+" "+q.description(video));
            if(step==HistoryQueue.State.FAILED) {
                HistoryLog.event("FAILED code=PPSDST_SAVE_EXCEPTION message=native_save_failed resolver=not_called_by_SD2");
            } else {
                HistoryLog.event("DISPATCHED evidence=hfz.jx_native_dispatch_returned command=PPSDST linked=unknown resolver=not_called_by_SD2");
                HistoryTransfer trial=new HistoryTransfer(q,video);
                worker.execute(()->trial.poll(0));
            }
            return;
        }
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
    private static boolean hasRecord(Object snapshot) throws Exception {
        Object optional=Class.forName("hsm").getMethod("f").invoke(snapshot);
        return Boolean.TRUE.equals(optional.getClass().getMethod("isPresent").invoke(optional));
    }
    static boolean fresh(TrackStore tracks,Object snapshot) throws Exception {
        return !hasRecord(snapshot) && !nativeName(tracks,snapshot).startsWith("ERROR_")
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
    static Object library(TrackStore tracks) throws Exception {
            var field=tracks.getClass().getDeclaredField("d");
            field.setAccessible(true);
            Object library=field.get(tracks);
            Object key=Class.forName("gwt").getMethod("j").invoke(null);
            Future<?> result=(Future<?>)Class.forName("hov").getMethod("a",String.class).invoke(library,key);
            Object optional=result.get(4,TimeUnit.SECONDS);
            return optional.getClass().getMethod("get").invoke(optional);
    }
    private String singlesIndex() {
        try {
            if(!valid()) return "UNVERIFIED";
            Object entity=library(tracks);
            Object keys=Class.forName("aofn").getMethod("l").invoke(entity);
            var decode=Class.forName("wip").getMethod("h",String.class);
            for(Object item:(Iterable<?>)keys)
                if(id.equals(decode.invoke(null,item))) return "PRESENT";
            return "ABSENT";
        } catch(Exception unavailable) { return "UNVERIFIED"; }
    }

    static State snapshotState(TrackStore tracks,String id) throws Exception {
        if(tracks==null) return State.WAITING;
        var future=tracks.patch_readTrackState(id);
        try {
            Object snapshot=future.get(2,TimeUnit.SECONDS);
            if(snapshot==null) return State.WAITING;
            String name=nativeName(tracks,snapshot);
            boolean present=hasRecord(snapshot);
            return HistoryOutcome.classify(name,present?transfer(snapshot):"TRANSFER_STATE_UNKNOWN",
                    present && tracks.patch_isDownloadComplete(snapshot));
        } finally {
            if(!future.isDone()) future.cancel(true);
        }
    }

    static boolean nativePlayable(TrackStore tracks, String id) throws Exception {
        return playableSnapshot(tracks,id)!=null;
    }

    private static Object playableSnapshot(TrackStore tracks,String id) throws Exception {
        var future=tracks.patch_readTrackState(id);
        try {
            Object snapshot=future.get(2,TimeUnit.SECONDS);
            if(snapshot==null || !hasRecord(snapshot)
                    || HistoryOutcome.classify(nativeName(tracks,snapshot),transfer(snapshot),
                        tracks.patch_isDownloadComplete(snapshot))!=State.COMPLETED) return null;
            return snapshot;
        } finally {
            if(!future.isDone()) future.cancel(true);
        }
    }

    static String downloadLabel(TrackStore tracks,String id,int position) throws Exception {
        Object snapshot=playableSnapshot(tracks,id);
        if(snapshot==null) return null;
        // The native OfflineVideoModel uses hsm.a() -> Optional<aoqt> for the local title.
        try {
            Object optional=Class.forName("hsm").getMethod("a").invoke(snapshot);
            Class<?> optionalType=Class.forName("j$.util.Optional");
            if(Boolean.TRUE.equals(optionalType.getMethod("isPresent").invoke(optional))) {
                Object metadata=optionalType.getMethod("get").invoke(optional);
                Class<?> model=Class.forName("aoqt");
                if(model.isInstance(metadata)) {
                    if(!id.equals(model.getMethod("getVideoId").invoke(metadata))) return null;
                    String title=(String)model.getMethod("getTitle").invoke(metadata);
                    String artist=(String)model.getMethod("getArtistNames").invoke(metadata);
                    return HistoryCollection.label(title,artist,position);
                }
            }
        } catch(ReflectiveOperationException unavailable) {
            // Optional presentation data must not block access to a playable download.
        }
        return HistoryCollection.label(null,null,position);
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
    private void poll(int step) {
        try {
            Object snapshot=read();
            String name=nativeName(tracks,snapshot);
            boolean present=hasRecord(snapshot);
            String raw=present?transfer(snapshot):"TRANSFER_STATE_UNKNOWN";
            boolean playable=tracks.patch_isDownloadComplete(snapshot);
            State update=HistoryOutcome.classify(name,raw,playable);
            if(!valid()) return;
            String evidence=" native="+HistoryLog.code(name)+" transfer="+HistoryLog.code(raw)
                    +" PLAYABLE="+playable+" transfer_record="+present+" queue_record="+"TRANSFER_STATE_TRANSFER_IN_QUEUE".equals(raw)
                    +" transferring="+"TRANSFER_STATE_TRANSFERRING".equals(raw);
            if(update==State.COMPLETED || update==State.REJECTED || update==State.FAILED) {
                String index=update==State.COMPLETED ? singlesIndex() : "UNVERIFIED";
                if(!valid()) return;
                String reason=update==State.COMPLETED?name:failureReason(snapshot,name);
                if(queue.finishTrial(account,id,HistoryQueue.State.valueOf(update.name()),reason,index)
                        && update==State.COMPLETED && valid()) {
                    try { HistorySync.rememberDownload(account,id); }
                    catch(java.io.IOException failure) { HistoryLog.event("COLLECTION index_write_failed"); }
                }
                String code=HistoryLog.code(reason.substring(reason.lastIndexOf(' ')+1));
                HistoryLog.event(update+evidence+" singles_index="+index+" PPSDST_UI=unverified"
                        +(update==State.COMPLETED?" offline_playback=untested":" code="+code+" message="
                        +HistoryLog.reason(name.startsWith("ERROR_POLICY")?name:code)));
                return;
            }
            if((update==State.ACCEPTED || update==State.DOWNLOADING) && update.ordinal()>state.ordinal()) {
                state=update;
                queue.observe(account,id,HistoryQueue.State.valueOf(update.name()));
                HistoryLog.event(update+evidence);
            } else HistoryLog.event("SNAPSHOT"+evidence);
        } catch(SecurityException changed) { return; }
        catch(Exception unavailable) { HistoryLog.event("OBSERVATION native_snapshot_unavailable"); }
        if(step>=29) {
            queue.timeout(account,id);
            HistoryLog.event("TIMEOUT last="+state+" final=unknown no_retry");
            return;
        }
        worker.schedule(()->poll(step+1),5,TimeUnit.SECONDS);
    }
}
