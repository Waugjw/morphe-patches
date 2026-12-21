package app.morphe.extension.music.patches;

import android.app.AlertDialog;
import android.content.*;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.preference.*;
import java.io.File;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import app.morphe.extension.music.patches.downloads.InAppDownloadState.TrackStore;
import app.morphe.extension.music.patches.smartdownloads.NativeConditions;
import app.morphe.extension.music.patches.smartdownloads.PrivateTrackTrial;
import app.morphe.extension.shared.innertube.BrowseResponseOuterClass.BrowseResponse;

@SuppressWarnings("deprecation")
public final class HistorySync {
    private static final ScheduledExecutorService jobs=Executors.newSingleThreadScheduledExecutor();
    private static final AtomicBoolean busy=new AtomicBoolean();
    static volatile Context context;
    private static volatile SharedPreferences prefs;
    private static volatile TrackStore store;
    private static volatile boolean enabled;
    private static final AtomicBoolean claimed=new AtomicBoolean();
    static boolean claim(HistoryQueue q) {
        return enabled && queue==q && claimed.compareAndSet(false,true);
    }
    private static ScheduledFuture<?> timer;
    private static volatile Thread scanning;
    static TrackStore currentStore() throws Exception {
        var field=app.morphe.extension.music.patches.downloads.InAppDownloadState.class.getDeclaredField("trackStore");
        field.setAccessible(true);
        return (TrackStore)field.get(null);
    }
    static TrackStore boundStore() { return store; }
    static boolean enabled() { return enabled; }
    private static synchronized void toggle(boolean on) {
        if(on) claimed.set(false);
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
    private static final String COLLECTION_TITLE="Tải xuống thông minh";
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
            return status+"\n"+q.evidence()+"\nỨng viên: "+q.ids().size()+" · Native xác nhận hoàn tất: "+q.count(HistoryQueue.State.COMPLETED)
                    +"\nChưa xác minh bộ sưu tập và khả năng phát ngoại tuyến.";
        } catch(Exception ignored) { return "Không xác minh được phiên"; }
    }
    static void attach(PreferenceGroup group) {
        CheckBoxPreference opt=new CheckBoxPreference(group.getContext());
        opt.setKey("morphe_sd2_observer");
        opt.setPersistent(false);
        opt.setOrder(-120);
        opt.setTitle("2.0 · Theo dõi một bài trong phiên này");
        opt.setSummary("Lập đề xuất cục bộ và theo dõi một bài nếu YouTube Music tự tải bài đó.");
        opt.setChecked(enabled);
        opt.setOnPreferenceChangeListener((p,v)->{ toggle(Boolean.TRUE.equals(v)); return true; });
        group.addPreference(opt);
        Preference downloads=new Preference(group.getContext());
        downloads.setTitle(COLLECTION_TITLE);
        downloads.setSummary("Chỉ hiện bài Smart Downloads mà trình tải gốc báo có thể phát.");
        downloads.setPersistent(false);
        downloads.setOnPreferenceClickListener(p->{ showDownloads(p.getContext()); return true; });
        group.addPreference(downloads);
        Preference manual=new Preference(group.getContext());
        manual.setTitle("Quan sát một lần tải thủ công");
        manual.setSummary("Ghi lệnh và trạng thái tải trong hai phút. Không sửa lệnh hoặc bản tải.");
        manual.setPersistent(false);
        manual.setOnPreferenceClickListener(p->{
            p.setSummary(HistoryManual.arm()
                    ? "Đã bật. Hãy tải một bài chưa có trong thư viện."
                    : "Chưa xác minh được tài khoản hiện tại.");
            return true;
        });
        group.addPreference(manual);
        Preference erase=new Preference(group.getContext());
        erase.setTitle("2.0 · Xóa hồ sơ trên máy");
        erase.setSummary("Tắt tải thông minh để ngừng đồng bộ");
        erase.setPersistent(false);
        erase.setOnPreferenceClickListener(p->{ clear(); p.setSummary("Đã yêu cầu xóa · Tắt tải thông minh để ngừng đồng bộ"); return true; });
        group.addPreference(erase);
    }
    static void rememberDownload(String account,String id) throws java.io.IOException {
        HistoryCollection.add(collectionDirectory(),account,id);
    }

    private static File collectionDirectory() {
        return new File(context.getApplicationInfo().dataDir,"no_backup");
    }

    private static final class DownloadRow {
        final String id,label;
        final boolean local;
        DownloadRow(String id,String label,boolean local) {
            this.id=id;
            this.label=label;
            this.local=local;
        }
    }

    private static void showDownloads(Context screen) {
        Handler main=new Handler(Looper.getMainLooper());
        collectionJobs.execute(()->{
            try {
                String account=activeCollectionAccount();
                TrackStore tracks=currentStore();
                if(account==null) throw new IllegalStateException();
                List<DownloadRow> rows=new ArrayList<>();
                for(String key:PrivateTrackTrial.playableTracks(screen,account,HistorySync::activeCollectionAccount)) {
                    rows.add(new DownloadRow(key,"Bài tải thử "+(rows.size()+1)+" · Đã lưu trên máy",true));
                }
                for(String id:tracks==null ? List.<String>of() : HistoryCollection.read(collectionDirectory(),account)) {
                    if(!account.equals(activeCollectionAccount())) return;
                    try {
                        String label=HistoryTransfer.downloadLabel(tracks,id,rows.size()+1);
                        if(label!=null) rows.add(new DownloadRow(id,label,false));
                    } catch(ExecutionException | TimeoutException unavailable) {
                        // A missing or stale snapshot cannot establish playability.
                    }
                }
                main.post(()->{
                    if(account.equals(activeCollectionAccount())) showDownloadRows(screen,account,tracks,rows);
                });
            } catch(Exception unavailable) {
                main.post(()->android.widget.Toast.makeText(screen,"Chưa đọc được kho tải của phiên hiện tại.",
                        android.widget.Toast.LENGTH_SHORT).show());
            }
        });
    }

    private static void showDownloadRows(Context screen,String account,TrackStore tracks,List<DownloadRow> rows) {
        var root=new android.widget.LinearLayout(screen);
        root.setOrientation(android.widget.LinearLayout.VERTICAL);
        var controls=new android.widget.LinearLayout(screen);
        List<String> privateKeys=new ArrayList<>();
        for(DownloadRow row:rows) if(row.local) privateKeys.add(row.id);
        var dialog=new AlertDialog.Builder(screen).setTitle(COLLECTION_TITLE+" ("+rows.size()+")")
                .setView(root)
                .setNeutralButton("Thử tải một bài",(d,index)->
                    PrivateTrackTrial.chooseSource(screen,account,HistorySync::activeCollectionAccount,
                            ()->backgroundDownloadLimit(account),collectionJobs))
                .setNegativeButton(android.R.string.cancel,null).create();

        for(boolean shuffle:new boolean[]{false,true}) {
            var button=new android.widget.Button(screen);
            button.setText(shuffle ? "Trộn bài tải thử" : "Phát bài tải thử");
            button.setEnabled(!privateKeys.isEmpty());
            button.setOnClickListener(v->{
                dialog.dismiss();
                List<String> order=HistoryCollection.playbackOrder(privateKeys,shuffle,new Random());
                PrivateTrackTrial.play(screen,account,HistorySync::activeCollectionAccount,collectionJobs,order);
            });
            controls.addView(button,new android.widget.LinearLayout.LayoutParams(0,-2,1));
        }
        root.addView(controls);
        if(rows.isEmpty()) {
            var empty=new android.widget.TextView(screen);
            empty.setText("Chưa có bài nào được xác nhận có thể phát.");
            root.addView(empty);
        } else {
            var list=new android.widget.ListView(screen);
            list.setAdapter(new android.widget.ArrayAdapter<DownloadRow>(screen,android.R.layout.simple_list_item_1,rows) {
                @Override public android.view.View getView(int position,android.view.View unused,android.view.ViewGroup parent) {
                    DownloadRow row=getItem(position);
                    var line=new android.widget.LinearLayout(screen);
                    var title=new android.widget.Button(screen);
                    title.setText(row.label);
                    title.setAllCaps(false);
                    title.setOnClickListener(v->{
                        dialog.dismiss();
                        if(row.local) PrivateTrackTrial.play(screen,account,HistorySync::activeCollectionAccount,
                                collectionJobs,List.of(row.id));
                        else openDownload(screen,account,tracks,row.id);
                    });
                    line.addView(title,new android.widget.LinearLayout.LayoutParams(0,-2,1));
                    var more=new android.widget.Button(screen);
                    more.setText("⋮");
                    more.setContentDescription("Tùy chọn bài tải xuống");
                    more.setOnClickListener(v->{
                        var menu=new android.widget.PopupMenu(screen,more);
                        menu.getMenu().add(row.local ? "Xóa tệp tải thử" : "Bỏ khỏi danh sách");
                        menu.setOnMenuItemClickListener(item->{
                            new AlertDialog.Builder(screen)
                                    .setMessage(row.local ? "Xóa tệp thử khỏi kho riêng?"
                                            : "Bỏ bài khỏi danh sách này và giữ bản tải trong YouTube Music?")
                                    .setNegativeButton(android.R.string.cancel,null)
                                    .setPositiveButton("Đồng ý",(confirm,which)->{
                                        dialog.dismiss();
                                        removeDownloadRow(screen,account,row);
                                    }).show();
                            return true;
                        });
                        menu.show();
                    });
                    line.addView(more);
                    return line;
                }
            });
            int height=(int)(Math.min(rows.size(),6)*56*screen.getResources().getDisplayMetrics().density);
            root.addView(list,new android.widget.LinearLayout.LayoutParams(-1,height));
        }
        dialog.show();
    }

    private static void removeDownloadRow(Context screen,String account,DownloadRow row) {
        collectionJobs.execute(()->{
            if(!account.equals(activeCollectionAccount())) return;
            try {
                if(row.local) PrivateTrackTrial.remove(screen,account,HistorySync::activeCollectionAccount,row.id);
                else HistoryCollection.remove(collectionDirectory(),account,row.id);
                new Handler(Looper.getMainLooper()).post(()->showDownloads(screen));
            } catch(Exception unavailable) {
                new Handler(Looper.getMainLooper()).post(()->android.widget.Toast.makeText(screen,
                        "Không thay đổi được danh sách.",android.widget.Toast.LENGTH_SHORT).show());
            }
        });
    }

    private static final ScheduledExecutorService collectionJobs=Executors.newSingleThreadScheduledExecutor();

    public static int backgroundDownloadLimit(String account) {
        try {
            SharedPreferences settings=prefs;
            String active=activeCollectionAccount();
            if(settings==null || active==null) return -1;
            if(!account.equals(active) || !settings.getBoolean(ENABLE,false)) return 0;
            int limit=settings.getInt(LIMIT,250);
            return account.equals(activeCollectionAccount()) ? limit : 0;
        } catch(Exception unavailable) { return 0; }
    }

    public static String activeCollectionAccount() {
        try { return HistoryCheck.active(HistoryCheck.provider); }
        catch(Exception unavailable) { return null; }
    }

    private static boolean collectionSession(String account,TrackStore tracks) {
        try {
            return account.equals(HistoryCheck.active(HistoryCheck.provider)) && tracks==currentStore();
        } catch(Exception unavailable) { return false; }
    }

    private static void openDownload(Context screen,String account,TrackStore tracks,String id) {
        Handler main=new Handler(Looper.getMainLooper());
        collectionJobs.execute(()->{
            try {
                if(!collectionSession(account,tracks) || !HistoryTransfer.nativePlayable(tracks,id)) {
                    throw new IllegalStateException();
                }
                main.post(()->{
                    if(!collectionSession(account,tracks)) return;
                    Intent watch=new Intent(Intent.ACTION_VIEW,Uri.parse("https://music.youtube.com/watch?v="+id));
                    watch.setPackage(screen.getPackageName());
                    try { screen.startActivity(watch); }
                    catch(ActivityNotFoundException unavailable) {
                        android.widget.Toast.makeText(screen,"Không mở được bài trong YouTube Music.",
                                android.widget.Toast.LENGTH_SHORT).show();
                    }
                });
            } catch(Exception unavailable) {
                main.post(()->android.widget.Toast.makeText(screen,"Bản tải hiện chưa thể phát.",
                        android.widget.Toast.LENGTH_SHORT).show());
            }
        });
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
                new HistorySync(id).sync();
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
            HistoryLog.event(next.ids().isEmpty()?"BLOCKED no_local_candidate":"LOCAL_SELECTED yes recommendation_only");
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
