package net.montoyo.wd.gal;

import java.util.ArrayDeque;

/** Scope is one local room instance. Recreating the browser must not reset this. */
final class RecoveryBudget {
    private final ArrayDeque<Long> recent=new ArrayDeque<>();
    private final ArrayDeque<Integer> steps=new ArrayDeque<>();
    boolean allow(int step,long now){
        while(!recent.isEmpty()&&now-recent.peekFirst()>=120_000_000_000L)recent.removeFirst();
        if(steps.contains(step)||recent.size()>=2)return false;
        recent.addLast(now);steps.addLast(step);
        if(steps.size()>16)steps.removeFirst();
        return true;
    }
}
