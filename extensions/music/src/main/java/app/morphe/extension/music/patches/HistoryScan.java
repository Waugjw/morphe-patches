package app.morphe.extension.music.patches;

import java.io.*;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;

final class HistoryScan implements Closeable {
    interface Page { java.util.Set<String> consume(HistoryCounts counts) throws Exception; }
    interface Source {
        Page fetch(String cursor) throws Exception;
        void check() throws Exception;
        void waitMs(long millis) throws InterruptedException;
        void progress(String report);
    }
    private final HistoryIndex index;
    final HistoryCounts counts;
    int pages, errors, emptyPages;
    enum Status { COMPLETE, PARTIAL, ERROR }
    Status status = Status.ERROR;
    boolean finished;
    private final java.util.Deque<String> pending = new java.util.ArrayDeque<>();
    private int loops;

    HistoryScan(File cache) throws Exception {
        pending.add("");
        index=new HistoryIndex(cache);
        counts=new HistoryCounts(index);
    }

    String report(String reason) {
        return status+" · "+pages+" trang · "+(errors+counts.malformed)+" lỗi · "+emptyPages+" trang không nhận diện mục\n"
                +counts.summary()+"\n"+reason;
    }

    String run(Source source) throws Exception {
        if (finished) throw new IllegalStateException();
        while (true) {
            Page page;
            int failures=0;
            while (true) {
                source.check();
                if (pages>0 || errors>0) source.waitMs(1500L << failures);
                source.check();
                try {
                    page=source.fetch(pending.element());
                    break;
                } catch (IOException | ExecutionException | TimeoutException ex) {
                    errors++;
                    if (++failures>=3) return report("Yêu cầu lỗi 3 lần · Chạm để tiếp tục");
                    source.progress(report("Lỗi yêu cầu · Đang thử lại"));
                }
            }
            source.check();
            int before=counts.withId;
            java.util.Set<String> next;
            try {
                next=page.consume(counts);
            } catch (IllegalArgumentException ex) {
                errors++;
                finished=true;
                return report("Dừng · Không nhận diện được cấu trúc trang hoặc phân trang");
            }
            page=null;
            pages++;
            if (counts.withId==before) emptyPages++;
            status = counts.distinct>0 ? Status.PARTIAL : Status.ERROR;
            pending.removeFirst();
            for (String cursor : next) {
                if (cursor.length()>16384 || pending.size()>=128) { counts.unsupported++; continue; }
                if (index.put('c',cursor,0)>=0) {
                    loops++;
                    errors++;
                } else pending.addLast(cursor);
            }
            if (pending.isEmpty()) {
                finished=true;
                if (loops>0) return report("Dừng · Mã phân trang lặp, kết quả một phần");
                if (counts.unsupported>0) return report("Đã bỏ "+counts.unsupported+" mã không hỗ trợ hoặc quá giới hạn");
                if (counts.distinct>0 && emptyPages==0 && counts.malformed==0 && counts.rows==counts.withId)
                    status=Status.COMPLETE;
                return report(counts.distinct==0 ? "Chưa xác nhận có lịch sử · Không thấy trang tiếp"
                        : "Hết chuỗi nhận diện được · Không xác nhận toàn bộ lịch sử tài khoản");
            }
            source.progress(report("Đang đọc · Chạm để tạm dừng"));
        }
    }

    public void close() throws IOException { pending.clear(); index.close(); }
}
