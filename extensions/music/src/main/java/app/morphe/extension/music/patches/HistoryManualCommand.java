package app.morphe.extension.music.patches;

/** Read-only classification of original commands. No payload is returned to callers. */
final class HistoryManualCommand {
    static final class Input {
        final String kind,id,offlineable;
        Input(String kind,String id,String offlineable) {
            this.kind=kind;
            this.id=id;
            this.offlineable=offlineable;
        }
    }

    private HistoryManualCommand() {}

    static Input classify(byte[] data) {
        if(data==null || data.length>128*1024) return null;
        try {
            ProtoMessage command=new ProtoMessage(data);
            ProtoMessage add=command.messageField(73080600);
            if(!add.isEmpty()) {
                String id=add.stringField(1);
                if(add.varintField(2)!=1 || !validId(id)) return null;
                return new Input("ADD",id,renderer(add.messagePath(4,60572968)));
            }
            ProtoMessage upsell=command.messageField(133724106);
            if(!upsell.isEmpty()) {
                if(!upsell.stringField(2).isEmpty()) return null;
                String id=upsell.stringField(1);
                return new Input("UPSELL",validId(id)?id:null,"ABSENT");
            }
        } catch(IllegalArgumentException malformed) {
            // Unknown or malformed data is not evidence.
        }
        return null;
    }

    static String renderer(ProtoMessage renderer) {
        if(renderer.isEmpty()) return "ABSENT";
        return renderer.varintField(1)==1 ? "TRUE" : "NOT_TRUE";
    }

    static boolean validId(String id) {
        return id!=null && id.matches("[a-zA-Z0-9_-]{11}");
    }
}
