package app.morphe.extension.music.patches;

import android.content.*;
import android.preference.*;
import java.io.File;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import app.morphe.extension.music.patches.downloads.InAppDownloadState.TrackStore;
import app.morphe.extension.music.patches.smartdownloads.NativeConditions;
import app.morphe.extension.shared.innertube.BrowseResponseOuterClass.BrowseResponse;

@SuppressWarnings("deprecation")
public final class HistorySync {
    private static final ScheduledExecutorService jobs=Executors.newSingleThreadScheduledExecutor();
    private static final AtomicBoolean busy=new AtomicBoolean();
    static volatile Context context;
    private static volatile SharedPreferences prefs;
    private static volatile TrackStore store;
    private static volatile boolean enabled;
    private static volatile HistoryRefresh refresh=new HistoryRefresh();
    private static final AtomicBoolean claimed=new AtomicBoolean();
    static boolean claim(HistoryQueue q) {
        return enabled && queue==q && claimed.compareAndSet(false,true);
    }
    private static ScheduledFuture<?> timer;
    private static volatile Thread scanning;
    private static TrackStore currentStore() throws Exception {
        var field=app.morphe.extension.music.patches.downloads.InAppDownloadState.class.getDeclaredField("trackStore");
        field.setAccessible(true);
        return (TrackStore)field.get(null);
    }
    static TrackStore boundStore() { return store; }
    static boolean enabled() { return enabled; }
    private static synchronized void toggle(boolean on) {
        if(on) { claimed.set(false); refresh=new HistoryRefresh(); }
        enabled=on;
        HistoryLog.enable(on);
        if(timer!=null) { timer.cancel(false); timer=null; }
        if(!on) {
            Thread task=scanning;
            if(task!=null) task.interrupt();
            clear();
            return;
        }
        timer=jobs.scheduleWithFixedDelay(HistorySync::kick,0,60,TimeUnit.SECONDS);
    }
    private static volatile HistoryQueue queue;
    private static volatile String status="Chờ Smart Downloads gốc";
    private static volatile int generation;
    private static final String ENABLE="enable_auto_offline";
    private static final String LIMIT="auto_offline_max_num_songs";
    private static final SharedPreferences.OnSharedPreferenceChangeListener listener=(p,k)->{
        if(!enabled) return;
        if(k==null || k.endsWith("_"+ENABLE) || k.endsWith("_"+LIMIT)) {
            if (prefs==null || !prefs.getBoolean(ENABLE,false)) clear();
            else { queue=null; kick(); }
        }
    };

    public static synchronized void start(SharedPreferences settings, Context app) {
        if(app==null || settings==null) return;

        context=app.getApplicationContext();
        prefs=settings;
        try { settings.registerOnSharedPreferenceChangeListener(listener); } catch(Exception ignored) {}
        if(enabled) kick();
    }

    static String summary() {
        try {
            HistoryQueue q=queue;
            if(q==null || !q.account.equals(scope())) return "Chưa có danh sách ưu tiên cho phiên này";
            return status+"\n"+q.evidence()+"\nỨng viên: "+q.ids().size()+" · Đã tải theo kho chung: "+q.count(HistoryQueue.State.COMPLETED)
                    +"\nChưa xác minh bộ sưu tập và khả năng phát ngoại tuyến.";
        } catch(Exception ignored) { return "Không xác minh được phiên"; }
    }
    static void attach(PreferenceGroup group) {
        CheckBoxPreference opt=new CheckBoxPreference(group.getContext());
        opt.setKey("morphe_sd2_observer");
        opt.setPersistent(false);
        opt.setOrder(-120);
        opt.setTitle("2.0 · Thử một bài trong phiên này");
        opt.setSummary("Yêu cầu Google làm mới một lần nếu chỉ mục trống. Google quyết định số bài. Theo dõi một bài, tắt để dừng theo dõi.");
        opt.setChecked(enabled);
        opt.setOnPreferenceChangeListener((p,v)->{ toggle(Boolean.TRUE.equals(v)); return true; });
        group.addPreference(opt);
        Preference erase=new Preference(group.getContext());
        erase.setTitle("2.0 · Xóa hồ sơ trên máy");
        erase.setSummary("Tắt tải thông minh để ngừng đồng bộ");
        erase.setPersistent(false);
        erase.setOnPreferenceClickListener(p->{ clear(); p.setSummary("Đã yêu cầu xóa · Tắt tải thông minh để ngừng đồng bộ"); return true; });
        group.addPreference(erase);
    }
    private static HistoryVault vault() {
        File dir=new File(context.getApplicationInfo().dataDir,"no_backup");
        dir.mkdirs();
        return new HistoryVault(dir);
    }
    private static synchronized void clear() {
        generation++;
        queue=null;
        store=null;
        HistoryNative.clear();
        jobs.execute(()->{
            try { vault().erase(); status="Đã xóa hồ sơ"; }
            catch(Exception e) { status="ERROR · Không xóa được hồ sơ"; }
        });
    }
    private static String scope() throws Exception {
        return enabled && prefs!=null && prefs.getBoolean(ENABLE,false) ? HistoryCheck.active(HistoryCheck.provider) : null;
    }
    static HistoryQueue inSession() throws Exception {
        HistoryQueue q=queue;
        return q!=null && store!=null && store==currentStore() && q.account.equals(scope()) ? q : null;
    }
    static HistoryQueue current() throws Exception {
        HistoryQueue q=inSession();
        return q!=null && NativeConditions.allow(context) ? q : null;
    }
    public static void kick() {
        if(!enabled || context==null || !busy.compareAndSet(false,true)) return;
        jobs.execute(()->{
            try {
                scanning=Thread.currentThread();
                if(!enabled) return;
                String id=scope();
                if(id==null || (queue!=null && !id.equals(queue.account))) {
                    HistoryLog.event("BLOCKED native_switch_off_or_session_unverified");
                    if(queue!=null || store!=null) clear();
                    return;
                }
                if(claimed.get()) return;
                if(!NativeConditions.allow(context)) { HistoryLog.event("DEFERRED local_conditions"); return; }
                TrackStore value=currentStore();
                if(value==null) { HistoryLog.event("BLOCKED no_native_track_store"); return; }
                if(value!=store) { queue=null; store=value; }
                HistoryRefresh attempt=refresh;
                new HistorySync(id).sync();
                if(enabled && attempt==refresh && !claimed.get()) attempt.request(queue);
            } catch(SecurityException e) { clear(); }
            catch(InterruptedException stopped) { Thread.currentThread().interrupt(); }
            catch(Exception e) { HistoryLog.event("BLOCKED sync_or_store_unavailable"); queue=null; status="ERROR · Không xác minh được phiên, hồ sơ hoặc dữ liệu"; }
            finally { scanning=null; busy.set(false); }
        });
    }

    private final String account;
    private final int version=generation;
    private final HistoryVault file=vault();
    private HistoryProfile profile;
    private HistoryScan scan;
    private HistorySync(String id) { account=id; }
    void check() throws Exception {
        if(version!=generation || !account.equals(scope())) throw new SecurityException();
        if(!NativeConditions.allow(context)) throw new InterruptedException();
    }
    void progress(String message) {
        status=message;
        if(scan.pages>0 && scan.pages%4==0) {
            try { check(); profile.pages=scan.pages; file.save(account,profile); }
            catch(Exception ex) { throw new IllegalStateException(ex); }
        }
    }
    private void sync() throws Exception {
        check();
        long now=System.currentTimeMillis();
        profile=file.load(account);
        if(profile==null || profile.retryAt<=now || profile.retryAt>now+21600000L) {
            profile=new HistoryProfile();
            profile.retryAt=now+900000;
            queue=null;
            file.save(account,profile);
            try(HistoryScan reader=new HistoryScan(context.getCacheDir())) {
                scan=reader;
                reader.counts.profile=profile;
                status=HistoryCheck.browse(context,reader,this);
                check();
                profile.pages=reader.pages;
                if(reader.finished && reader.pages>0) profile.retryAt=System.currentTimeMillis()+21600000L;
                file.save(account,profile);
            }
        }
        check();
        if(queue==null) {
            if(scan==null) {
                status="Hồ sơ cục bộ · "+profile.pages+" trang";
                HistoryCheck.browse(context,null,this);
            }
            int slots=prefs.getInt(LIMIT,250);
            TrackStore tracks=store;
            HistoryQueue next=HistorySelector.plan(account,profile,slots,id -> completed(tracks,id));
            check();
            if(tracks!=currentStore()) return;
            for(String id:next.ids()) next.describe(id,profile.selection(id));
            synchronized(HistorySync.class) {
                check();
                queue=next;
            }
            HistoryLog.event(next.ids().isEmpty()?"BLOCKED no_local_candidate":"LOCAL_SELECTED yes preflight_native_refresh");
            int trialVersion=version;
            HistoryTransfer.watchdog(()->{
                if(!enabled || trialVersion!=generation || next.hasTrial()) return;
                HistoryLog.event(queue==next ? next.waitReason() : "WAIT plan_replaced_before_callback");
            });

        }
    }
    private boolean completed(TrackStore tracks,String id) throws Exception {
        if(tracks==null) return true;
        if(version!=generation || !account.equals(scope()) || tracks!=store) throw new InterruptedException();
        var result=tracks.patch_readTrackState(id);
        try {
            Object state=result.get(4,TimeUnit.SECONDS);
            if(version!=generation || !account.equals(scope()) || tracks!=store) throw new InterruptedException();
            if(state==null || tracks.patch_isDownloadComplete(state)) return true;
            return !HistoryTransfer.fresh(tracks,state);
        } finally { if(!result.isDone()) result.cancel(true); }
    }
    void home(AndroidAutoPatch.PhoneBrowseClient client) throws Exception {
        String browse="FEmusic_home";
        for(int page=0; page<2 && browse!=null; page++) {
            Thread.sleep(1500);
            check();
            if(client!=HistoryCheck.client) return;
            var future=client.patch_requestBrowse(browse,Runnable::run);
            try {
                var response=BrowseResponse.parseFrom(future.get(25,TimeUnit.SECONDS).patch_getResponse().toByteArray());
                check();
                if(client!=HistoryCheck.client) return;
                var artists=HistoryCounts.artists(AndroidAutoBrowseResponseParser.sectionList(response));
                var items=page==0 ? AndroidAutoBrowseResponseParser.homePage(response).items()
                                  : AndroidAutoBrowseResponseParser.libraryItems(response);
                browse=null;
                for(var item:items) {
                    byte[] command=item.tapCommandBytes();
                    if(page==0 && browse==null) browse=HistorySelector.mix(command);
                    String id=HistorySelector.audio(profile,item.tapStartsPlayback()?command:item.playCommandBytes(),artists);
                    if(page==1 && id!=null && profile.home.containsKey(id)) profile.mix.add(id);
                }
            } catch(ExecutionException | TimeoutException | IllegalArgumentException ex) { return; }
            finally { if(!future.isDone()) future.cancel(true); }
        }
    }
}
