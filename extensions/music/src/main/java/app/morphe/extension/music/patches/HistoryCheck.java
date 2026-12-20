package app.morphe.extension.music.patches;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.preference.Preference;
import android.preference.PreferenceGroup;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import app.morphe.extension.music.patches.AndroidAutoPatch.PhoneBrowseClient;
import app.morphe.extension.shared.innertube.BrowseResponseOuterClass.BrowseResponse;

/** Explicit read-only probe. Never call Home, change history settings, or submit downloads. */
@SuppressWarnings("deprecation")
public final class HistoryCheck {
    static volatile Object provider;
    static volatile PhoneBrowseClient client;

    public static void accounts(Object value) { provider = value; }
    public static void bind(PhoneBrowseClient value) { client = value; }

    private static final Handler main = new Handler(Looper.getMainLooper());
    private static volatile Thread worker;
    private static volatile HistoryScan saved;
    private static Object owner, account;
    private static java.lang.ref.WeakReference<Preference> view = new java.lang.ref.WeakReference<>(null);
    private static String last = "Chạm để đọc lịch sử. Chỉ hiển thị thống kê trên máy.";
    private static final Runnable expire = () -> {
        if (worker == null && saved != null) {
            discard();
            show("Phiên tạm dừng đã hết hạn · Chạm để đọc lại");
        }
    };

    static String active(Object source) throws Exception {
        if (source == null) return null;
        Object value = Class.forName("aach").getMethod("e").invoke(source);
        return HistoryAccount.key(value);
    }

    private static void discard() {
        try { if (saved != null) saved.close(); } catch (java.io.IOException ignored) {}
        saved = null;
        owner = account = null;
    }

    private static void show(String message) {
        last = message;
        Preference p = view.get();
        if (p == null) return;
        p.setTitle(worker != null ? "Tạm dừng đọc lịch sử" :
                saved != null ? "Tiếp tục đọc lịch sử" : "Kiểm tra lịch sử YouTube Music 2");
        p.setSummary(message);
    }

    public static void attach(PreferenceGroup group) {
        String key = "morphe_history_check";
        if (group.findPreference(key) != null) return;
        HistorySync.attach(group);
        Preference check = new Preference(group.getContext());
        check.setKey(key);
        check.setPersistent(false);
        check.setOrder(-110);
        view = new java.lang.ref.WeakReference<>(check);
        show(last);
        check.setOnPreferenceClickListener(p -> {
            view = new java.lang.ref.WeakReference<>(p);
            if (worker != null) {
                worker.interrupt();
                show("Đang tạm dừng…");
                return true;
            }
            main.removeCallbacks(expire);
            Context context = p.getContext().getApplicationContext();
            worker = new Thread(() -> run(context), "MusicHistoryCheck");
            show("Đang kết nối…");
            worker.start();
            return true;
        });
        group.addPreference(check);
        Preference cancel = new Preference(group.getContext());
        cancel.setTitle("Hủy và xóa phiên kiểm tra");
        cancel.setPersistent(false);
        cancel.setOrder(-109);
        cancel.setOnPreferenceClickListener(p -> {
            if (worker != null) { cancelRequested = true; worker.interrupt(); }
            else { discard(); show("Đã xóa phiên kiểm tra"); }
            return true;
        });
        group.addPreference(cancel);
        Preference report = new Preference(group.getContext());
        report.setTitle("Xem thống kê và lý do dừng");
        report.setPersistent(false);
        report.setOrder(-108);
        report.setOnPreferenceClickListener(p -> {
            new android.app.AlertDialog.Builder(p.getContext())
                    .setTitle("History Check 2")
                    .setMessage("Smart Downloads 2.0\n"+HistorySync.summary()+"\n\nKiểm tra thủ công\n"+last + "\n\nSố liệu chỉ phản ánh các mục đọc được. Không xác nhận toàn bộ lịch sử tài khoản.")
                    .setPositiveButton(android.R.string.ok, null).show();
            return true;
        });
        group.addPreference(report);
    }

    private static volatile boolean cancelRequested;

    private static void run(Context context) {
        String result;
        boolean resume = false;
        try {
            if (saved == null) {
                owner = provider;
                account = active(owner);
                if (account == null) throw new SecurityException();
                saved = new HistoryScan(context.getCacheDir());
            }
            checkSession();
            result = read(context);
            checkSession();
            resume = !saved.finished;
        } catch (InterruptedException ex) {
            resume = saved != null;
            result = resume ? saved.report("Tạm dừng · Tiếp tục trong 10 phút") : "Đã dừng";
        } catch (SecurityException | ReflectiveOperationException ex) {
            result = provider == null ? "Mở cài đặt tải xuống YouTube Music rồi thử lại"
                    : "Chưa đăng nhập, ẩn danh hoặc đổi phiên · Đã bỏ dữ liệu";
        } catch (Exception | LinkageError failure) {
            result = "Dừng · " + failure.getClass().getSimpleName();
            if (saved != null) { saved.errors++; result = saved.report(result); }
        }
        final String message = result;
        final boolean keep = resume;
        main.post(() -> {
            worker = null;
            if (cancelRequested) {
                cancelRequested = false;
                discard();
                show("Đã hủy và xóa phiên kiểm tra");
                return;
            }
            if (saved != null) {
                try { checkSession(); }
                catch (Exception ex) { discard(); show("Phiên thay đổi · Đã bỏ dữ liệu"); return; }
            }
            if (keep) main.postDelayed(expire, 600000);
            else discard();
            show(message);
        });
    }

    private static void checkSession() throws Exception {
        if (owner == null || account == null || !account.equals(active(provider)))
            throw new SecurityException();
    }

    private static String read(Context context) throws Exception {
        return browse(context,saved,null);
    }

    static synchronized String browse(Context context, HistoryScan scan, HistorySync job) throws Exception {
        return withClient(context,current -> {
            if(current==null) {
                if(scan==null) return "Home chưa sẵn sàng";
                scan.errors++;
                return scan.report("Kiểm tra patch Android Auto · Chạm để tiếp tục");
            }
            if(scan==null) { job.home(current); return ""; }
            String result=scan.run(new HistoryScan.Source() {
                public void check() throws Exception {
                    if (Thread.interrupted()) throw new InterruptedException();
                    if (job==null) checkSession(); else job.check();
                    if (current != client) throw new SecurityException();
                }
                public void waitMs(long ms) throws InterruptedException { Thread.sleep(ms); }
                public void progress(String message) { if (job==null) main.post(() -> show(message)); else job.progress(message); }
                public HistoryScan.Page fetch(String cursor) throws Exception {
                    var future = cursor.isEmpty()
                            ? current.patch_requestBrowse("FEmusic_history",Runnable::run)
                            : current.patch_requestBrowseContinuation(cursor,Runnable::run);
                    AndroidAutoPatch.PhoneBrowseResponse page;
                    try { page = future.get(25,TimeUnit.SECONDS); }
                    finally { if (!future.isDone()) future.cancel(true); }
                    check();
                    return counts -> consume(page, counts);
                }
            });
            if (job!=null) job.home(current);
            return result;
        });
    }

    static byte[] originalAdd(Context context,String account,String id) throws Exception {
        return withClient(context,current -> {
            if(current==null || current!=client || !account.equals(active(provider))) return null;
            var future=current.patch_requestBrowse("FEmusic_history",Runnable::run);
            try {
                var page=future.get(20,TimeUnit.SECONDS);
                if(current!=client || !account.equals(active(provider))) return null;
                var response=BrowseResponse.parseFrom(page.patch_getResponse().toByteArray());
                return HistoryOutcome.command(AndroidAutoBrowseResponseParser.sectionList(response),id);
            } finally { if(!future.isDone()) future.cancel(true); }
        });
    }

    private interface ClientAction<T> { T apply(PhoneBrowseClient current) throws Exception; }
    private static synchronized <T> T withClient(Context context,ClientAction<T> action) throws Exception {
        CountDownLatch ready = new CountDownLatch(1);
        ServiceConnection conn = new ServiceConnection() {
            public void onServiceConnected(ComponentName name, IBinder binder) { ready.countDown(); }
            public void onServiceDisconnected(ComponentName name) { client = null; }
        };
        Intent intent = new Intent("android.media.browse.MediaBrowserService").setClassName(
                context.getPackageName(), "com.google.android.apps.youtube.music.mediabrowser.MusicBrowserService");
        boolean bound = context.bindService(intent,conn,Context.BIND_AUTO_CREATE);
        try {
            return action.apply(bound && ready.await(10,TimeUnit.SECONDS) ? client : null);
        } finally { if (bound) context.unbindService(conn); }
    }

    static java.util.Set<String> consume(AndroidAutoPatch.PhoneBrowseResponse page, HistoryCounts counts) throws Exception {
        var response = BrowseResponse.parseFrom(page.patch_getResponse().toByteArray());
        ProtoMessage sections = AndroidAutoBrowseResponseParser.sectionList(response);
        java.util.Map<String,String> artists = HistoryCounts.artists(sections);
        for (var item : AndroidAutoBrowseResponseParser.libraryItems(response)) {
            byte[] play = item.tapStartsPlayback() ? item.tapCommandBytes() : item.playCommandBytes();
            if (play==null) play=new byte[0];
            String artist = null;
            try { artist = artists.get(new ProtoMessage(play).messageField(48687757).stringField(1)); }
            catch (IllegalArgumentException ignored) { }
            counts.row(play, item.title(), artist);
        }
        return HistoryCounts.next(sections, counts);
    }
}
