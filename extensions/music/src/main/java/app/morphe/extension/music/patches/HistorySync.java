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
    private static volatile Context context;
    private static volatile SharedPreferences prefs;
    private static volatile TrackStore store;
    private static volatile HistoryQueue queue;
    private static volatile String status="Chờ Smart Downloads gốc";
    private static volatile int generation;
    private static final String ENABLE="enable_auto_offline";
    private static final String LIMIT="auto_offline_max_num_songs";
    private static final SharedPreferences.OnSharedPreferenceChangeListener listener=(p,k)->{
        if(k==null || k.endsWith("_"+ENABLE) || k.endsWith("_"+LIMIT)) {
            if (prefs==null || !prefs.getBoolean(ENABLE,false)) clear();
            else { queue=null; kick(); }
        }
    };

    public static synchronized void start(SharedPreferences settings, Context app) {
        if(app==null || settings==null) return;
        boolean first=context==null;
        context=app.getApplicationContext();
        prefs=settings;
        try { settings.registerOnSharedPreferenceChangeListener(listener); } catch(Exception ignored) {}
        if(first) jobs.scheduleWithFixedDelay(HistorySync::kick,10,60,TimeUnit.SECONDS);
    }
    public static void bindStore(TrackStore value) { store=value; }
    static String summary() {
        try {
            HistoryQueue q=queue;
            if(q==null || !q.account.equals(scope())) return "Chưa có danh sách ưu tiên cho phiên này";
            return status+"\n"+q.evidence()+"\nỨng viên: "+q.ids().size()+" · Đã tải theo kho chung: "+q.count(HistoryQueue.State.COMPLETED)
                    +"\nChưa xác minh bộ sưu tập và khả năng phát ngoại tuyến.";
        } catch(Exception ignored) { return "Không xác minh được phiên"; }
    }
    static void attach(PreferenceGroup group) {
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
        HistoryNative.clear();
        jobs.execute(()->{
            try { vault().erase(); status="Đã xóa hồ sơ"; }
            catch(Exception e) { status="ERROR · Không xóa được hồ sơ"; }
        });
    }
    private static String scope() throws Exception {
        return prefs!=null && prefs.getBoolean(ENABLE,false) ? HistoryCheck.active(HistoryCheck.provider) : null;
    }
    static HistoryQueue inSession() throws Exception {
        HistoryQueue q=queue;
        return q!=null && q.account.equals(scope()) ? q : null;
    }
    static HistoryQueue current() throws Exception {
        HistoryQueue q=queue;
        return q!=null && q.account.equals(scope()) && NativeConditions.allow(context) ? q : null;
    }
    public static void kick() {
        if(context==null || !busy.compareAndSet(false,true)) return;
        jobs.execute(()->{
            try {
                String id=scope();
                if(id==null || (queue!=null && !id.equals(queue.account))) { clear(); return; }
                if(NativeConditions.allow(context)) new HistorySync(id).sync();
            } catch(SecurityException e) { clear(); }
            catch(Exception e) { queue=null; status="ERROR · Không xác minh được phiên, hồ sơ hoặc dữ liệu"; }
            finally { busy.set(false); }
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
            if(scan==null) status="Hồ sơ cục bộ · "+profile.pages+" trang";
            int slots=prefs.getInt(LIMIT,250);
            List<String> plan=profile.choose(slots,Collections.emptySet());
            HistoryQueue next=new HistoryQueue(account,plan);
            inspect(next);
            check();
            queue=next;

        } else inspect(queue);
    }
    private void inspect(HistoryQueue q) throws Exception {
        TrackStore tracks=store;
        if(tracks==null || !q.account.equals(scope())) return;
        for(String id:q.ids()) {
            if(q.state(id)!=HistoryQueue.State.QUEUED && q.state(id)!=HistoryQueue.State.SUBMITTED) continue;
            if(version!=generation || !q.account.equals(scope())) throw new SecurityException();
            var result=tracks.patch_readTrackState(id);
            try {
                Object state=result.get(4,TimeUnit.SECONDS);
                if(version!=generation || !q.account.equals(scope())) throw new SecurityException();
                if(tracks!=store) return;
                if(state!=null && tracks.patch_isDownloadComplete(state))
                    q.observe(account,id,HistoryQueue.State.COMPLETED);
            } catch(ExecutionException | TimeoutException ex) { return; }
            finally { if(!result.isDone()) result.cancel(true); }
        }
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
                for(var item:items) try {
                    byte[] command=item.tapCommandBytes();
                    var tap=new ProtoMessage(command==null ? new byte[0] : command);
                    String list=tap.messageField(48687626).stringField(2);
                    if(browse==null && list.startsWith("VLRD")) browse=list;
                    byte[] play=item.tapStartsPlayback()?command:item.playCommandBytes();
                    if(play==null) continue;
                    var watch=new ProtoMessage(play).messageField(48687757);
                    String id=watch.stringField(1);
                    if(id.matches("[a-zA-Z0-9_-]{11}") && watch.messagePath(136656028,136657325).varintField(2)==1)
                        profile.recommend(id,artists.get(id));
                } catch(IllegalArgumentException ignored) {}
            } catch(ExecutionException | TimeoutException | IllegalArgumentException ex) { return; }
            finally { if(!future.isDone()) future.cancel(true); }
        }
    }
}
