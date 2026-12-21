package app.morphe.extension.music.patches;

import android.os.SystemClock;
import android.util.Log;
import android.view.View;

import com.google.protobuf.MessageLite;

import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import app.morphe.extension.music.patches.downloads.InAppDownloadState.TrackStore;
import app.morphe.extension.shared.Logger;

/** A short, opt-in observer of a manual download. It never submits or stores a command. */
public final class HistoryManual {
    private static final String TAG="MorpheSD2Manual";
    private static final String SENDER="com.google.android.libraries.youtube.rendering.elements.sender_view";
    private static final ScheduledExecutorService worker=Executors.newSingleThreadScheduledExecutor();
    private static Trial trial;

    private HistoryManual() {}

    private static final class Trial {
        final String account;
        final long expires=SystemClock.elapsedRealtime()+120_000;
        String originalId;
        boolean originalSeen, nativeSeen, upsellSeen, rewriteSeen;
        Trial(String account) { this.account=account; }
    }

    public static synchronized boolean arm() {
        String account=HistorySync.activeCollectionAccount();
        trial=account==null?null:new Trial(account);
        if(trial==null) return false;
        log("ARMED next_single_manual_download");
        return true;
    }

    private static boolean current(Trial value) {
        return value!=null && value==trial && value.expires>SystemClock.elapsedRealtime()
                && value.account.equals(HistorySync.activeCollectionAccount());
    }

    public static synchronized void original(Object command,Map<?,?> context) {
        try {
            if(!current(trial) || trial.nativeSeen || trial.originalSeen || context==null
                    || !(context.get(SENDER) instanceof View) || !(command instanceof MessageLite)) return;
            HistoryManualCommand.Input input=HistoryManualCommand.classify(((MessageLite)command).toByteArray());
            if(input==null) return;
            trial.originalSeen=true;
            trial.originalId=input.id;
            log("ORIGINAL "+input.kind+" offlineable="+input.offlineable+" id="+HistoryLog.mask(input.id));
        } catch(Exception | LinkageError unavailable) { /* Do not interfere with the resolver. */ }
    }

    public static synchronized void upsell(Object command,Object response) {
        try {
            if(!current(trial) || trial.nativeSeen || trial.upsellSeen
                    || !(command instanceof MessageLite) || !(response instanceof MessageLite)) return;
            HistoryManualCommand.Input input=HistoryManualCommand.classify(((MessageLite)command).toByteArray());
            if(input==null || !input.kind.equals("UPSELL") || input.id==null || !input.id.equals(trial.originalId)) return;
            byte[] data=((MessageLite)response).toByteArray();
            if(data.length>128*1024) return;
            ProtoMessage body=new ProtoMessage(data);
            HistoryManualCommand.Input reply=HistoryManualCommand.classify(body.messageField(6).serializedBytes());
            trial.upsellSeen=true;
            log("ORIGINAL_RESPONSE "+(reply!=null && input.id.equals(reply.id)
                    ? reply.kind+" offlineable="+reply.offlineable : "no_matching_add")
                    +" dialog="+!body.messageField(3).isEmpty());
        } catch(Exception | LinkageError unavailable) { /* Diagnostic only. */ }
    }

    public static synchronized void generated(String id) {
        try {
            if(!current(trial) || trial.nativeSeen || trial.rewriteSeen || !id.equals(trial.originalId)) return;
            trial.rewriteSeen=true;
            log("REWRITE morphe_generated_endpoint");
        } catch(Exception | LinkageError unavailable) { /* Diagnostic only. */ }
    }

    public static synchronized void replaced(Object response) {
        try {
            if(response==null || !current(trial) || trial.nativeSeen || trial.rewriteSeen || !trial.upsellSeen) return;
            trial.rewriteSeen=true;
            log("REWRITE offline_response_replaced");
        } catch(Exception | LinkageError unavailable) { /* Diagnostic only. */ }
    }

    public static synchronized void nativeSave(String id,Object renderer) {
        try {
            if(!current(trial) || trial.nativeSeen || !HistoryManualCommand.validId(id)
                    || (trial.originalId!=null && !trial.originalId.equals(id))) return;
            String flag="UNKNOWN";
            if(renderer instanceof MessageLite) {
                byte[] data=((MessageLite)renderer).toByteArray();
                if(data.length<=128*1024) flag=HistoryManualCommand.renderer(new ProtoMessage(data));
            }
            trial.nativeSeen=true;
            Trial owner=trial;
            log("NATIVE_SAVE id="+HistoryLog.mask(id)+" linked_to_tap="+id.equals(owner.originalId)
                    +" offlineable="+flag);
            worker.execute(()->poll(owner,id,false,null));
        } catch(Exception | LinkageError unavailable) { /* Diagnostic only. */ }
    }

    private static void poll(Trial owner,String id,boolean observedTransfer,HistoryOutcome.State previous) {
        synchronized(HistoryManual.class) {
            if(trial!=owner || !owner.account.equals(HistorySync.activeCollectionAccount())) return;
            if(!current(owner)) {
                log("END timeout");
                trial=null;
                return;
            }
        }
        try {
            TrackStore store=HistorySync.currentStore();
            HistoryOutcome.State state=HistoryTransfer.snapshotState(store,id);
            synchronized(HistoryManual.class) {
                if(!current(owner)) return;
                if(state!=previous) log("TRANSFER "+state+(state==HistoryOutcome.State.COMPLETED
                        ? " newly_observed="+observedTransfer : ""));
                if(state==HistoryOutcome.State.COMPLETED || state==HistoryOutcome.State.FAILED
                        || state==HistoryOutcome.State.REJECTED) {
                    trial=null;
                    return;
                }
            }
            boolean transferring=observedTransfer || state==HistoryOutcome.State.ACCEPTED
                    || state==HistoryOutcome.State.DOWNLOADING;
            worker.schedule(()->poll(owner,id,transferring,state),1,TimeUnit.SECONDS);
        } catch(Exception | LinkageError unavailable) {
            worker.schedule(()->poll(owner,id,observedTransfer,previous),2,TimeUnit.SECONDS);
        }
    }

    private static void log(String line) {
        Log.i(TAG,line);
        if(Logger.isDebugEnabled()) Logger.printDebug(()->"["+TAG+"] "+line);
    }
}
