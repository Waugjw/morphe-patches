package app.morphe.extension.music.patches;

import com.google.protobuf.CodedOutputStream;

/** YTM 9.50.51 hnx.d(hsm) returns the named aauc enum. Unknown is not success. */
final class HistoryOutcome {
    enum State { WAITING, DISPATCHED, ACCEPTED, DOWNLOADING, REJECTED, COMPLETED, FAILED }
    static State dispatch(Runnable resolver) {
        try {
            resolver.run();
            return State.DISPATCHED;
        } catch(RuntimeException rejectedLocally) { return State.FAILED; }
    }
    static State classify(String name, String raw, boolean complete) {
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

    // Read a service item from the exact tapped shelf row. Never manufacture an ADD
    // from a watch ID, copy sibling actions or change the offlineability renderer.
    static byte[] command(ProtoMessage sections,String id) throws java.io.IOException {
        if(id==null || !id.matches("[a-zA-Z0-9_-]{11}")) return null;
        for(ProtoMessage section:sections.repeatedMessageField(1)) {
            for(int shelf:new int[]{91303872,175617300}) {
                for(ProtoMessage child:section.messageField(shelf).repeatedMessageField(shelf==91303872?2:3)) {
                    ProtoMessage row=child.messageField(161429595);
                    if(!id.equals(row.messagePath(5,48687757).stringField(1))) continue;
                    for(ProtoMessage entry:row.messagePath(9,66439850).repeatedMessageField(1)) {
                        ProtoMessage endpoint=entry.messagePath(66441155,3,73080600);
                        if(!id.equals(endpoint.stringField(1)) || endpoint.varintField(2)!=1) continue;
                        ProtoMessage policy=endpoint.messagePath(4,60572968);
                        if(policy.varintField(1)!=1 || !policy.messageField(2).isEmpty()) continue;
                        byte[] data=endpoint.serializedBytes();
                        if(data.length>65536) return null;
                        byte[] out=new byte[CodedOutputStream.computeByteArraySize(73080600,data)];
                        CodedOutputStream writer=CodedOutputStream.newInstance(out);
                        writer.writeByteArray(73080600,data);
                        writer.flush();
                        return out;
                    }
                }
            }
        }
        return null;
    }
}
