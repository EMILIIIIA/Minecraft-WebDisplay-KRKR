package net.montoyo.wd.gal;

import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Pattern;

/** Immutable KAG checkpoint. The ordered choices are identified by their script targets. */
public record StoryState(String storage, String label, int line, int column, int depth,
                         Mode mode, String tag, int auto, int skip, String dialogue, String chart, List<Choice> choices) {
    public enum Mode { RUN, INTRO, TEXT, WAIT, STOP, PAUSE, CHOICE, BLOCK, MENU }
    public record Choice(String text,String storage,String target) {}
    private static final Pattern HASH=Pattern.compile("[0-9a-f]{64}");
    public boolean stable(){return mode==Mode.INTRO||mode==Mode.WAIT||mode==Mode.STOP||mode==Mode.PAUSE||mode==Mode.CHOICE||menu();}
    boolean menu(){return mode==Mode.MENU;}
    boolean notice(){return mode==Mode.PAUSE&&tag.startsWith("wd-notice/")&&auto==0&&skip==0&&choices.isEmpty();}
    boolean overlay(){return menu()||notice();}
    boolean clickable(){return !voting()&&mode!=Mode.BLOCK&&!(menu()&&tag.equals("wd-transition"));}
    // A coordinate belongs to one surface. Never reinterpret it as a button
    // on a new page, even if the outer KAGEnv script cursor hasn't moved.
    boolean acceptsClickFrom(StoryState before){
        if(before==null||!clickable()||mode!=before.mode)return false;
        if(stable()||movie()||before.movie())return equals(before);
        return sameRoute(before)&&line==before.line&&tag.equals(before.tag)
                &&auto==before.auto&&skip==before.skip;
    }
    // Only explicit movie playback and movie-wait tags accept a transient skip.
    // In particular, timed text, music label waits and menu scripts are not movies.
    public boolean movie(){
        return mode==Mode.RUN && switch(tag.toLowerCase(Locale.ROOT)){
            case "sysmovie","movie","playvideo","wm" -> true;
            default -> false;
        };
    }
    public boolean sameMovie(StoryState other){
        return other!=null && movie() && other.movie() && storage.equals(other.storage)
                && label.equals(other.label) && line==other.line && column==other.column
                && depth==other.depth && tag.equals(other.tag);
    }
    public boolean voting(){return mode==Mode.CHOICE;}
    boolean idlePage(){return mode==Mode.WAIT&&auto==0&&skip==0&&choices.isEmpty();}
    boolean sameRoute(StoryState other){
        return other!=null&&storage.equals(other.storage)&&label.equals(other.label)
                &&depth==other.depth&&chart.equals(other.chart);
    }
    public String position(){return storage+" "+label+" "+line+":"+column+" "+chart+" "+mode+" "+dialogue.substring(0,10);}
    private static String field(String s){
        if(s.length()>256||s.chars().anyMatch(c->c<32||c==127||c==167))throw new IllegalArgumentException();
        return s;
    }
    private static int number(String s,int max){
        int n=Integer.parseInt(s);
        if(n<0||n>max)throw new IllegalArgumentException();
        return n;
    }
    static StoryState parse(String raw){
        int stride=3;
        String[] f=raw.split("\t",-1);
        if(f.length<11||f.length>11+16*stride||(f.length-11)%stride!=0||!HASH.matcher(f[9]).matches())throw new IllegalArgumentException();
        var mode=Mode.valueOf(f[5]);
        if((mode==Mode.CHOICE)!=(f.length>11)||f[0].isBlank())throw new IllegalArgumentException();
        var choices=new ArrayList<Choice>();
        for(int i=11;i<f.length;i+=stride){
            if(f[i].isBlank())throw new IllegalArgumentException();
            choices.add(new Choice(field(f[i]),field(f[i+1]),field(f[i+2])));
        }
        return new StoryState(field(f[0]),field(f[1]),number(f[2],Integer.MAX_VALUE),number(f[3],Integer.MAX_VALUE),
                number(f[4],10000),mode,field(f[6]),number(f[7],100),number(f[8],100),f[9],field(f[10]),List.copyOf(choices));
    }
    byte[] wire(){
        StringJoiner out=new StringJoiner("\t");
        out.add(storage).add(label).add(""+line).add(""+column).add(""+depth).add(mode.name()).add(tag)
                .add(""+auto).add(""+skip).add(dialogue).add(chart);
        for(Choice c:choices)out.add(c.text).add(c.storage).add(c.target);
        return out.toString().getBytes(StandardCharsets.UTF_8);
    }
}
