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
    // A native NEXT has no coordinates. A confirmation may still finish
    // changing its last tag while the rendered page remains the same.
    static boolean sameTextPage(StoryState before,StoryState current){
        return before!=null&&current!=null&&before.idlePage()&&current.idlePage()
                &&before.sameRoute(current)&&before.line()==current.line()&&before.column()==current.column()
                &&before.dialogue().equals(current.dialogue())
                &&!BLANK.equals(current.dialogue());
    }
}
