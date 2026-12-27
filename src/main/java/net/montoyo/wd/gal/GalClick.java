package net.montoyo.wd.gal;

import java.nio.charset.StandardCharsets;

/** One user gesture, one delivery ticket per VM. A replay gets a new ticket,
 * a retransmission keeps the original. Local menu gestures never advance the journal. */
record GalClick(int id, int ticket, int step, Source source, boolean local,
                GalAction action, StoryState before) {
    enum Source { HAND, LASER }
    enum Result { CHANGED, HANDLED, UNCHANGED, SHORTCUT, GUARDED }

    GalClick {
        if(id<=0||ticket<=0||step<(local?0:1)||action.kind()!=GalAction.Kind.CLICK
                ||!action.valid()||!before.clickable()||local&&!before.overlay())
            throw new IllegalArgumentException("Invalid click");
    }

    GalPacket dispatch(GalPacket room){
        String text=id+":"+ticket+":"+source+":"+(local?1:0)+":"+action.wire();
        return new GalPacket(GalPacket.Op.POINTER,room.pos(),room.face(),room.id(),step,text,before.wire());
    }
    static GalClick read(GalPacket p){
        String[] parts=p.text().split(":",5);
        if(parts.length!=5||!(parts[3].equals("1")||parts[3].equals("0")))throw new IllegalArgumentException();
        return new GalClick(Integer.parseInt(parts[0]),Integer.parseInt(parts[1]),p.value(),
                Source.valueOf(parts[2]),parts[3].equals("1"),GalAction.parse(parts[4]),view(p));
    }
    static StoryState view(GalPacket p){
        if(p.data().length==0||p.data().length>8192)throw new IllegalArgumentException();
        return StoryState.parse(new String(p.data(),StandardCharsets.UTF_8));
    }
    GalPacket receipt(GalPacket room, Result result, StoryState observed){
        return new GalPacket(GalPacket.Op.POINTER_ACK,room.pos(),room.face(),room.id(),step,
                ticket+":"+result,observed.wire());
    }
    Result result(GalPacket p){
        String[] parts=p.text().split(":",2);
        if(parts.length!=2||p.value()!=step||Integer.parseInt(parts[0])!=ticket)
            throw new IllegalArgumentException();
        return Result.valueOf(parts[1]);
    }
}
