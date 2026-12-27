package net.montoyo.wd.gal;

import java.util.*;

/** Votes for one ordered set of options. Only advance while the room agrees on the branch. */
final class VoteRound {
    private static final int DURATION=600, REJOIN=200, RETRY=40;
    private final LinkedHashMap<UUID,Integer> choices=new LinkedHashMap<>();
    private final Set<UUID> suspended=new HashSet<>();
    private int left=DURATION,holdUntil,retryAt;

    int seconds(){return (left+19)/20;}
    boolean hasVote(UUID player){return choices.containsKey(player);}
    void cast(UUID player,int option){
        // A changed vote is new. Repeating the same command keeps the original priority.
        if(choices.getOrDefault(player,0)!=option)choices.putLast(player,option);
    }
    void suspend(UUID player,int tick){
        if(suspended.add(player))holdUntil=Math.max(holdUntil,tick+REJOIN);
    }
    void saveFailed(int tick){
        left=RETRY;
        retryAt=tick+RETRY;
    }
    enum Status { WAIT, REMIND, TALLY }
    Status tick(int tick,Collection<UUID> voters){
        suspended.removeAll(voters);
        if(!suspended.isEmpty()&&tick<holdUntil)return Status.WAIT;
        choices.keySet().retainAll(voters);
        // Departures cannot turn an incomplete vote into immediate unanimity.
        if(--left>0&&(!suspended.isEmpty()||choices.size()<voters.size()||tick<retryAt))return Status.WAIT;
        suspended.clear();
        if(!choices.isEmpty())return Status.TALLY;
        left=DURATION;
        return Status.REMIND;
    }

    record Result(int option,int votes) {}
    /** A first-round tie requires a fresh ballot. */
    Optional<Result> tally(int count,UUID owner,boolean runoff){
        int[] scores=new int[count+1];
        choices.values().forEach(i->scores[i]++);
        int best=Arrays.stream(scores).max().orElseThrow();
        if(!runoff&&Arrays.stream(scores).filter(v->v==best).count()>1)return Optional.empty();
        int preferred=choices.getOrDefault(owner,0);
        int option=scores[preferred]==best?preferred:
                choices.values().stream().filter(i->scores[i]==best).findFirst().orElseThrow();
        return Optional.of(new Result(option,best));
    }
}
