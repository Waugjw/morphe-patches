package app.morphe.extension.music.patches;

import java.util.*;

/** States represent evidence, never a successful return from a void resolver. */
final class HistoryQueue {
    enum State { QUEUED, DISPATCHED, ACCEPTED, DOWNLOADING, COMPLETED, OFFLINE_PLAYABLE, FAILED, REJECTED }
    final String account;
    private final Map<String,State> states = new LinkedHashMap<>();
    HistoryQueue(String account, List<String> planned) {
        this.account=Objects.requireNonNull(account);
        for (String id:planned) {
            states.put(id,State.QUEUED);
        }
    }

    // Only correlate the original object from the account-verified singles group.
    private final Map<String,java.lang.ref.WeakReference<Object>> matches=new HashMap<>();
    private final Set<String> submitted=new HashSet<>();
    private int responses, groups;
    synchronized boolean hasResponse() { return responses>0; }
    synchronized void response(int singles) { responses++; groups+=singles; }
    synchronized void match(String id,Object item) {
        if(item!=null && state(id)==State.QUEUED)
            matches.put(id,new java.lang.ref.WeakReference<>(item));
    }
    private final Map<String,String> descriptions=new HashMap<>();
    void describe(String id,String value) { descriptions.put(id,value); }
    String description(String id) { return descriptions.getOrDefault(id,"source=unknown"); }
    private boolean selected;
    synchronized String waitReason() {
        if(responses==0) return "WAIT no_verified_native_response";
        if(groups==0) return "WAIT no_native_singles";
        if(matches.isEmpty()) return "WAIT no_matching_candidate_observed";
        return "WAIT matched_but_no_PPSDST_dispatch_observed";
    }
    synchronized boolean hasTrial() { return selected; }
    synchronized boolean selectOne(Map<String,Object> candidates,boolean failed) {
        if(selected) return false;
        for(String id:states.keySet()) {
            dispatch(account,"PPSDST",id,candidates.get(id),failed);
            if(selected) return true;
        }
        return false;
    }
    synchronized void dispatch(String scope,String playlist,String id,Object item,boolean failed) {
        if(selected || !account.equals(scope) || state(id)!=State.QUEUED || !"PPSDST".equals(playlist) || item==null || !matches.containsKey(id)
                || matches.get(id).get()!=item) return;
        selected=true;
        states.put(id,failed ? State.FAILED : State.DISPATCHED);
        if(!failed) submitted.add(id);
    }
    private String trial="";
    synchronized void timeout(String scope,String id) {
        if(account.equals(scope) && submitted.contains(id))
            trial="\n"+state(id)+" · Hết thời gian theo dõi · Chưa có kết quả cuối";
    }
    synchronized boolean finishTrial(String scope,String id,State outcome,String reason,String index) {
        if(!submitted.contains(id) || !observe(scope,id,outcome)) return false;
        trial="\n"+outcome+" · "+reason+" · Chỉ mục bài đơn: "+index;
        return true;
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
        if (!submitted.contains(id) || !account.equals(scope) || before==null || before==State.REJECTED || before==State.FAILED || before==State.OFFLINE_PLAYABLE) return false;
        if (update==State.OFFLINE_PLAYABLE && before!=State.COMPLETED) return false;
        if (update.ordinal()<=before.ordinal() || (before==State.COMPLETED && update!=State.OFFLINE_PLAYABLE)) return false;
        states.put(id,update);
        return true;
    }

    synchronized State state(String id) { return states.get(id); }
    synchronized int count(State state) {
        int n=0;
        for(State value:states.values()) if (value==state) n++;
        return n;
    }
    synchronized List<String> ids() { return new ArrayList<>(states.keySet()); }
}
