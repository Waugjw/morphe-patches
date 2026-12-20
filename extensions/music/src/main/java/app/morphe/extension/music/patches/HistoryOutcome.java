package app.morphe.extension.music.patches;

/** YTM 9.50.51 hnx.d(hsm) returns the named aauc enum. Unknown is not success. */
final class HistoryOutcome {
    enum State { WAITING, DISPATCHED, ACCEPTED, DOWNLOADING, REJECTED, COMPLETED, FAILED }
    static State classify(String name, String raw, boolean complete) {
        if(name==null || raw==null) return State.WAITING;
        if(!name.startsWith("ERROR_")) {
            if("TRANSFER_STATE_FAILED".equals(raw)) return State.FAILED;
            if("TRANSFER_STATE_TRANSFER_IN_QUEUE".equals(raw) || "TRANSFER_STATE_PRE_TRANSFER".equals(raw))
                return State.ACCEPTED;
            if("TRANSFER_STATE_TRANSFERRING".equals(raw)) return State.DOWNLOADING;
            if(!"TRANSFER_STATE_COMPLETE".equals(raw)) return State.WAITING;
        }
        switch(name) {
            case "PLAYABLE": return complete ? State.COMPLETED : State.WAITING;
            case "ERROR_POLICY":
            case "ERROR_NOT_PLAYABLE":
            case "ERROR_EXPIRED":
            case "ERROR_EXPIRED_RENTAL": return State.REJECTED;
            default: return name.startsWith("ERROR_") ? State.FAILED : State.WAITING;
        }
    }
}
