package net.montoyo.wd.gal;

import java.util.ArrayDeque;

/** Scope is one local room instance. Recreating the browser must not reset this. */
final class RecoveryBudget {
    private final ArrayDeque<Long> recent=new ArrayDeque<>();
    private final ArrayDeque<Integer> steps=new ArrayDeque<>();
    private int reissued=-1;

    // Only a confirmed room rollback can reuse a scene number. Do not clear
    // the rate window or allow an endless cycle of rollbacks at one step.
    void caughtUp(int scene,int loaded,int local,int confirmed){
        // A cold read can fall back one checkpoint and replay the vote.
        // Only CAUGHT_UP at the actual rollback page authorizes a retry.
        if(scene>0&&loaded>=0&&(loaded==confirmed||loaded==confirmed-1)
                &&local==confirmed&&confirmed==scene-1&&java.util.Collections.frequency(steps,scene)==1)
            reissued=scene;
    }

    static boolean stalled(int silentTicks,boolean firstSceneRun,StoryState state){
        // The normal heartbeat is about two seconds. Only shorten the timeout
        // if even the first post-receipt heartbeat never came. A movie or a
        // long but responsive transition must retain its normal allowance.
        return silentTicks>=900||silentTicks>=400&&firstSceneRun&&state!=null
                &&state.mode()==StoryState.Mode.RUN&&!state.movie();
    }

    static boolean noReceipt(int silentTicks,boolean pendingScene,StoryState state){
        return silentTicks>=400&&pendingScene&&state!=null&&state.idlePage();
    }
    boolean allow(int step,long now){
        while(!recent.isEmpty()&&now-recent.peekFirst()>=120_000_000_000L)recent.removeFirst();
        boolean retry=step==reissued;
        reissued=-1;
        if((!retry&&steps.contains(step))||recent.size()>=2)return false;
        recent.addLast(now);steps.addLast(step);
        if(steps.size()>16)steps.removeFirst();
        return true;
    }
}
