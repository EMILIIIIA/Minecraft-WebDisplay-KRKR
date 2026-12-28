package net.montoyo.wd.gal;

/** One restore request. A Minecraft tick is not a new browser observation. */
final class RestoreCheck {
    static boolean protect(GalAction.Kind kind,StoryState before){
        return kind==GalAction.Kind.NEXT||kind==GalAction.Kind.CLICK
                &&before!=null&&before.menu()&&"wd-dialog".equals(before.tag());
    }
    static int quietTicks(StoryState before,StoryState current,boolean recovering){
        int quiet=RoomBookmark.dialogQuietTicks(before,current);
        // A confirmation can show the final dialogue for ~2.5 s before the
        // last tag changes. Only extend the wait for a protected restore.
        return recovering&&quiet>0?Math.max(quiet,70):quiet;
    }
    private int samples,ticks;

    void observe(boolean matches){
        if(!matches)reset();
        else if(samples<2)samples++;
    }
    void reset(){samples=ticks=0;}
    boolean ready(){
        if(samples==0)return false;
        if(ticks<4)ticks++;
        return ticks>=4&&samples>=2;
    }
    static boolean expired(boolean hot,long elapsedNanos,int silentTicks){
        // Hot loads can finish just past six seconds. Keep a second of
        // headroom before the room's 180 tick deadline at normal tick rate.
        return silentTicks>=900||elapsedNanos>=(hot?8_000_000_000L:45_000_000_000L);
    }
}
