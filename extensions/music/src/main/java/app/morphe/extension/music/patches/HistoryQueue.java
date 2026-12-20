package app.morphe.extension.music.patches;

import java.util.*;

/** States represent evidence, never a successful return from a void resolver. */
final class HistoryQueue {
    enum State { QUEUED, SUBMITTED, ACCEPTED, DOWNLOADING, COMPLETED, OFFLINE_PLAYABLE, FAILED, REJECTED }
    final String account;
    private final Map<String,Integer> priorities = new LinkedHashMap<>();
    private final Map<String,State> states = new LinkedHashMap<>();
    HistoryQueue(String account, List<String> planned) {
        this.account=Objects.requireNonNull(account);
        for (String id:planned) {
            priorities.putIfAbsent(id,priorities.size());
            states.put(id,State.QUEUED);
        }
    }

    // Only correlate the original object from the account-verified singles group.
    private final Map<String,java.lang.ref.WeakReference<Object>> matches=new HashMap<>();
    private final Set<String> submitted=new HashSet<>();
    private int responses, groups;
    synchronized void response(int singles) { responses++; groups+=singles; }
    synchronized void match(String id,Object item) {
        if(item!=null && state(id)==State.QUEUED)
            matches.put(id,new java.lang.ref.WeakReference<>(item));
    }
    synchronized void dispatch(String scope,String playlist,String id,Object item,boolean failed) {
        if(!"PPSDST".equals(playlist) || item==null || !matches.containsKey(id)
                || matches.get(id).get()!=item) return;
        if(failed) { observe(scope,id,State.FAILED); return; }
        if(observe(scope,id,State.SUBMITTED)) submitted.add(id);
    }
    private String trial="";
    synchronized void timeout(String scope,String id) {
        if(account.equals(scope) && submitted.contains(id))
            trial="\n"+state(id)+" · Hết thời gian theo dõi · Chưa có kết quả cuối";
    }
    synchronized void finishTrial(String scope,String id,State outcome,String reason,String index) {
        if(!submitted.contains(id) || !observe(scope,id,outcome)) return;
        trial="\n"+outcome+" · "+reason+" · Chỉ mục bài đơn: "+index;
    }
    synchronized String evidence() {
        int complete=0;
        for(String id:submitted) if(state(id)==State.COMPLETED) complete++;
        return "Phản hồi đúng phiên: "+responses+" · Nhóm bài đơn: "+groups
                +"\nKhớp đề xuất: "+matches.size()+" · Có trong lệnh PPSDST: "+submitted.size()+" · Lỗi lưu: "+count(State.FAILED)
                +"\nKho chung báo hoàn tất sau lệnh: "+complete+trial;
    }

    synchronized boolean observe(String scope,String id,State update) {
        State before=states.get(id);
        if (!account.equals(scope) || before==null || before==State.REJECTED || before==State.FAILED || before==State.OFFLINE_PLAYABLE) return false;
        if (update==State.OFFLINE_PLAYABLE && before!=State.COMPLETED) return false;
        if (update.ordinal()<=before.ordinal() || (before==State.COMPLETED && update!=State.OFFLINE_PLAYABLE)) return false;
        states.put(id,update);
        return true;
    }

    synchronized State state(String id) { return states.get(id); }
    synchronized int priority(String id) {
        State s=states.get(id);
        return s==State.QUEUED ? priorities.get(id) : Integer.MAX_VALUE;
    }
    synchronized int count(State state) {
        int n=0;
        for(State value:states.values()) if (value==state) n++;
        return n;
    }
    synchronized List<String> ids() { return new ArrayList<>(states.keySet()); }

    // Reorder only existing, typed native objects. Do not create, remove or edit any payload.
    <T> List<T> order(List<T> entries, java.util.function.Function<T,String> id) {
        List<T> copy=new ArrayList<>(entries);
        Map<T,Integer> scores=new IdentityHashMap<>();
        for (T item:copy) scores.put(item,priority(id.apply(item)));
        copy.sort(Comparator.comparingInt(scores::get));
        return copy;
    }
}
