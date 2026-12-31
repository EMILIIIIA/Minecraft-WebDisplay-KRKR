package net.montoyo.wd.gal;

import java.util.ArrayDeque;

/** Bounded activity history for one player VM. Never count journal catch-up. */
final class JumpWindow {
    private static final int LIMIT=10, WINDOW=20*240;
    private final ArrayDeque<Integer> jumps=new ArrayDeque<>();

    // Space live scene commands across three slots. A large room must
    // not make the last participant wait for every previous client.
    static int delay(int ordinal){
        return Math.floorMod(ordinal,3)*20;
    }

    void sent(int tick){
        if(jumps.size()==LIMIT)jumps.removeFirst();
        jumps.addLast(tick);
    }

    boolean due(int tick){
        return jumps.size()==LIMIT&&tick-jumps.getFirst()<WINDOW;
    }

    private static final String BLANK=RoomBookmark.hash(new byte[0]);
    static final int REQUEST_TICKS=300;

    // Bind a direct shortcut to the reporting player's actual rendered
    // page. A fresh sample of the same state does not change the revision.
    // Leaving and returning to identical text does.
    record Intent(int mode,StoryState page,int revision,int expires){
        static Intent create(int mode,StoryState page,int revision,int tick){
            if((mode!=2&&mode!=4)||page==null||!page.idlePage()||BLANK.equals(page.dialogue()))return null;
            return new Intent(mode,page,revision,tick+REQUEST_TICKS);
        }
        boolean matches(StoryState current,int nowRevision,int tick){
            return tick<expires&&revision==nowRevision&&page.equals(current);
        }
    }

    // A native NEXT has no coordinates. A confirmation may still finish
    // changing its last tag while the rendered page remains the same.
    private static boolean effect(String tag){
        return "quake".equals(tag)||"stopquake".equals(tag);
    }
    private static boolean stop(String tag){
        return "p".equals(tag)||"l".equals(tag);
    }
    static boolean sameTextPage(StoryState before,StoryState current){
        return before!=null&&current!=null&&before.idlePage()&&current.idlePage()
                &&before.sameRoute(current)&&before.line()==current.line()&&before.column()==current.column()
                &&before.dialogue().equals(current.dialogue())
                &&!BLANK.equals(current.dialogue())
                &&(before.tag().equals(current.tag())
                ||stop(before.tag())&&effect(current.tag())||effect(before.tag())&&stop(current.tag()));
    }
}
