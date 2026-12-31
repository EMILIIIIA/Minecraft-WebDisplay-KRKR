package net.montoyo.wd.gal;

/** One restore request. A Minecraft tick is not a new browser observation. */
final class RestoreCheck {
    // Local to one room slot. An actual title press must have led directly
    // to this exact page. Never accept a server-supplied button or command.
    static final class Entry {
        private int seq;
        private StoryState title,page;
        private String button="";
        void arm(GalClick click,String hit){
            if(click.local())return;
            seq=0;title=page=null;button="";
            if(!click.menuPress()||click.before().mode()!=StoryState.Mode.STOP||
                    !hit.matches("(?:[0-9]{1,5},){8}[A-Za-z0-9_-]{1,32}"))return;
            seq=click.step();title=click.before();button=hit;
        }
        void observe(int step,StoryState state){
            if(seq==0||page!=null||step!=seq)return;
            if(RoomBookmark.textPage(state))page=state;
            else if(state.voting()||state.menu()||state.mode()==StoryState.Mode.STOP
                    ||state.mode()==StoryState.Mode.WAIT||state.mode()==StoryState.Mode.BLOCK)seq=0;
        }
        String hit(int step,StoryState target){
            return seq!=0&&step==seq&&target.equals(page)?button:"";
        }
        String match(int step,StoryState target,StoryState live){
            return live.equals(title)?hit(step,target):"";
        }
    }

    // Starting a page load over the logo can paint the bottom of the last
    // line into a partially initialized layer. Let the normal opening
    // skipper reach the title before issuing the bookmark, with a bounded
    // fallback for a stationary intro.
    static boolean initializeWindows(StoryState target,boolean sawIntro,boolean hot,boolean retry){
        // A box from another renderer describes one viewport. It cannot create
        // the other message layers or initialize them for the next page.
        return sawIntro&&!hot&&!retry&&(RoomBookmark.textPage(target)||target.voting());
    }
    static boolean deferIntro(StoryState target,StoryState live,boolean hot,boolean retry,int ticks){
        return ticks<160&&live.auto()==0&&live.skip()==0&&
                initializeWindows(target,live.mode()==StoryState.Mode.INTRO,hot,retry);
    }

    // A peer's current box cannot initialize the game's other dialogue
    // windows. Keep title preparation for the first page, including rooms
    // restored without any earlier journal entries.
    static boolean needsTitleSetup(StoryState target,java.util.stream.Stream<StoryState> history){
        return RoomBookmark.textPage(target)&&history.noneMatch(s->s!=null
                &&(s.mode()==StoryState.Mode.WAIT||s.voting()));
    }

    // Only the cold bookmark's own non-interactive cursor may consume a
    // timing permit. Loading midway through normal play must never do so.
    static boolean timedWait(boolean hot,StoryState target,StoryState current){
        return !hot&&target.idlePage()&&current.mode()==StoryState.Mode.RUN
                &&current.auto()==0&&current.skip()==0&&current.sameRoute(target)
                &&current.line()==target.line()&&current.column()==target.column()
                &&(current.tag().equals("wait")||current.tag().equals("wt"));
    }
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
        else if(samples<3)samples++;
    }
    void reset(){samples=ticks=0;}
    boolean ready(boolean noText){
        // A custom image page can have the same cursor and empty digest
        // through a redraw. Require the second independent post-load echo.
        // A different load token, menu or transient state resets both counts.
        if(samples==0)return false;
        int minimum=noText?8:4;
        if(ticks<minimum)ticks++;
        return ticks>=minimum && samples>=(noText?3:2);
    }
    static boolean expired(boolean hot,boolean longIntro,long elapsedNanos,int silentTicks){
        // A title or a confirmed cold restore may play a full sequence.
        // Leave headroom under the server's 2400-tick cold-load deadline.
        if(!hot&&longIntro)return silentTicks>=900||elapsedNanos>=95_000_000_000L;
        return expired(hot,elapsedNanos,silentTicks);
    }
    static boolean expired(boolean hot,long elapsedNanos,int silentTicks){
        // Hot loads can finish just past six seconds. Keep a second of
        // headroom before the room's 180 tick deadline at normal tick rate.
        return silentTicks>=900||elapsedNanos>=(hot?8_000_000_000L:45_000_000_000L);
    }
}
