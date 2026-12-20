package app.morphe.extension.music.patches;

import java.util.*;

/** States represent evidence, never a successful return from a void resolver. */
final class HistoryQueue {
    enum State { QUEUED, ACCEPTED, DOWNLOADING, COMPLETED, OFFLINE_PLAYABLE, FAILED }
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

    synchronized boolean observe(String scope,String id,State update) {
        State before=states.get(id);
        if (!account.equals(scope) || before==null || before==State.FAILED || before==State.OFFLINE_PLAYABLE) return false;
        if (update==State.OFFLINE_PLAYABLE && before!=State.COMPLETED) return false;
        if (update.ordinal()<=before.ordinal() || (before==State.COMPLETED && update==State.FAILED)) return false;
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
