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

    // A common one-button notice can arrive in separate reports, especially
    // just after the shared native jump. Keep its press in the ordinary
    // queue while the other clients catch up. Equal views dispatch at once.
    static boolean settlingNotice(StoryState scene,int age,boolean sharedSearch){
        return scene!=null&&scene.notice()&&age<(sharedSearch?32:8);
    }

    // Compare each recipient to the same gesture. The age of the host's
    // overlay says nothing about how far an uplink has progressed. A
    // different page is evidence of a private notice only after the press
    // has had a full grace interval and a fresh, settled report for NEXT.
    enum NoticeScope { SHARED, PENDING, LOCAL }
    static NoticeScope noticeScope(StoryState notice,StoryState other,StoryState previous,
                                   int pressAge,boolean fresh){
        if(notice==null||!notice.notice()||other==null)return NoticeScope.PENDING;
        if(notice.equals(other))return NoticeScope.SHARED;
        if(!fresh||settlingNotice(notice,pressAge,true)||!other.stable()||other.equals(previous)
                ||other.mode()==StoryState.Mode.PAUSE&&!other.notice()
                ||!other.clickable()&&!other.voting())return NoticeScope.PENDING;
        return NoticeScope.LOCAL;
    }

    // Only two consecutive, shared left presses on menu surfaces can
    // dismiss a checked option. Replays get fresh monotonically increasing tickets.
    boolean menuPress(){
        return !local && action.arg()==0 && (before.mode()==StoryState.Mode.STOP || before.menu());
    }
    boolean canDismissAfter(GalClick opener){
        return opener!=null && opener.menuPress() && menuPress() &&
                opener.ticket<ticket && opener.step+1==step;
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
