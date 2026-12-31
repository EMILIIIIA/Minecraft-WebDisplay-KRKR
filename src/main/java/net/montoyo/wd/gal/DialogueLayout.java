package net.montoyo.wd.gal;

/** Ephemeral placement, measured on a live message layer in its native canvas.
 * Deliberately not part of StoryState, the save format, or the input log. */
record DialogueLayout(int canvasWidth,int canvasHeight,int width,int height,int left,int top) {
    static final String CAPABILITY="dialogue-layout-1";
    // A hot load reuses the same message layer, including any correction
    // received from a peer. Only a cold load can establish new provenance.
    static boolean followingAfterLoad(boolean following,boolean hot,boolean requested,String receipt){
        return hot?following:requested&&CAPABILITY.equals(receipt);
    }
    // A late redraw may reset a corrected layer without changing the text.
    // Rate-limit per live page. A retry needs a fresh sample after the send.
    static final class Alignment {
        private int page,lastSend,attempts;
        void reset(){page=attempts=0;}
        boolean request(Sample current,DialogueLayout target,int now,int heard){
            if(current.id()<=0||target==null)return false;
            if(page!=current.id()){page=current.id();attempts=0;}
            if(target.equals(current.box()))return false;
            if(attempts>=3||attempts>0&&(heard<=lastSend||now-lastSend<12))return false;
            lastSend=now;attempts++;
            return true;
        }
    }
    DialogueLayout {
        if(canvasWidth<1||canvasHeight<1||canvasWidth>16384||canvasHeight>16384||
                width<1||width>canvasWidth||height<1||height>canvasHeight/2||
                left<0||top<0||left>canvasWidth-width+canvasWidth/64||top>canvasHeight-height+canvasHeight/64)
            throw new IllegalArgumentException("Invalid dialogue bounds");
    }
    String wire(){return canvasWidth+","+canvasHeight+","+width+","+height+","+left+","+top;}
    static DialogueLayout parse(String text){
        if(text==null||text.isEmpty()||text.length()>35||!text.matches("[0-9]{1,5}(,[0-9]{1,5}){5}"))return null;
        String[] v=text.split(",");
        try{
            return new DialogueLayout(Integer.parseInt(v[0]),Integer.parseInt(v[1]),Integer.parseInt(v[2]),
                    Integer.parseInt(v[3]),Integer.parseInt(v[4]),Integer.parseInt(v[5]));
        }catch(IllegalArgumentException bad){return null;}
    }
    record Sample(int id,DialogueLayout box) {
        static final Sample NONE=new Sample(0,null);
        static Sample parse(String s){
            if(s==null||s.isEmpty()||s.length()>46)return NONE;
            int at=s.indexOf(',');
            try{
                int id=Integer.parseInt(at<0?s:s.substring(0,at));
                return id>0?new Sample(id,at<0?null:DialogueLayout.parse(s.substring(at+1))):NONE;
            }catch(NumberFormatException bad){return NONE;}
        }
    }
}
