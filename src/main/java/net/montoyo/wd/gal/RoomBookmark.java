package net.montoyo.wd.gal;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.function.Consumer;
import java.util.regex.Pattern;

import static net.montoyo.wd.gal.GalPacket.Op.ROOM_PART;

/** One immutable KAGEnv bookmark, without the thumbnail. Never accepts paths. */
record RoomBookmark(StoryState state,byte[] body) {
    static final int MAX=1024*1024;
    RoomBookmark {
        if(state==null||!savable(state))throw new IllegalArgumentException("当前状态不可保存");
        if(body.length==0)throw new IllegalArgumentException("播放器未返回有效书签");
        if(body.length<24||body.length>MAX)throw new IllegalArgumentException("房间书签长度无效");
        int w=(body[0]&255)+((body[1]&255)<<8),h=(body[2]&255)+((body[3]&255)<<8);
        // (0,0) is an unwrapped KAG TextStream. Both forms must pass the
        // same bounded decompression and literal validation below.
        if((w==0)!=(h==0)||w>2048||h>2048)
            throw new IllegalArgumentException("不支持的书签格式");
        new Literal(text(body)).check();
    }
    // KRKR TextStream stores either a UTF-16LE BOM or a mode-2 zlib stream.
    // Keep the original bytes for KAG, but inspect the exact decoded literal
    // on both ends. Bound the output before allocating or inflating anything.
    static String text(byte[] body){
        ByteBuffer in=ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN);
        in.position(4);
        int magic=Short.toUnsignedInt(in.getShort());
        if(magic==0xfefe){
            if(in.remaining()<19||in.get()!=2||Short.toUnsignedInt(in.getShort())!=0xfeff)
                throw new IllegalArgumentException("不支持的书签编码");
            long packed=in.getLong(), plain=in.getLong();
            if(packed!=in.remaining()||packed<=0||plain<20||plain>MAX||(plain&1)!=0)
                throw new IllegalArgumentException("无效的书签压缩长度");
            var z=new Inflater();
            try{
                z.setInput(in);
                byte[] output=new byte[(int)plain+1];
                int used=0;
                while(!z.finished()&&used<output.length){
                    int count=z.inflate(output,used,output.length-used);
                    if(count==0&&!z.finished())break;
                    used+=count;
                }
                if(!z.finished()||used!=plain||z.getRemaining()!=0)
                    throw new IllegalArgumentException("书签解压长度不符");
                in=ByteBuffer.wrap(output,0,used);
            }catch(DataFormatException e){
                throw new IllegalArgumentException("书签压缩数据损坏",e);
            }finally{z.end();}
        }else if(magic!=0xfeff)throw new IllegalArgumentException("不支持的书签格式");
        try{return StandardCharsets.UTF_16LE.newDecoder().decode(in).toString();}
        catch(CharacterCodingException bad){throw new IllegalArgumentException("书签正文编码无效",bad);}
    }
    private static final String EMPTY_DIALOGUE=hash(new byte[0]);
    // WAIT is valid even if a custom renderer exposes no redraw commands.
    // Never treat two empty digests as positive evidence of equal text.
    static boolean unreportedText(StoryState state){
        return state.idlePage()&&EMPTY_DIALOGUE.equals(state.dialogue());
    }
    static boolean textPage(StoryState state){
        return state.idlePage()&&state.tag().equals("p")&&!EMPTY_DIALOGUE.equals(state.dialogue());
    }
    // The player hashes the current rendered text, including an empty page.
    // Keep genuinely blank waits eligible after a bounded quiet period.
    static int dialogQuietTicks(StoryState before,StoryState current){
        if(before==null || current==null || !current.idlePage())return 0;
        // Closing a single-button notice may reveal a timed blank at the
        // same cursor before the real page. Treat it like a blank after a
        // dialog. A captioned wait does not need this extra notice delay.
        if(before.notice())return unreportedText(current)?100:0;
        if(!before.menu() || !"wd-dialog".equals(before.tag()))return 0;
        return unreportedText(current)?100:12;
    }
    static boolean savable(StoryState s){
        return (s.voting()||s.mode()==StoryState.Mode.WAIT)&&s.auto()==0&&s.skip()==0;
    }
    static String hash(byte[] bytes){
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));}
        catch(NoSuchAlgorithmException impossible){throw new AssertionError(impossible);}
    }
    void send(GalPacket room,int serial,Consumer<GalPacket> out){
        String header=body.length+" "+hash(body)+" ";
        for(int offset=0;offset<body.length;offset+=GalPacket.LIMIT){
            out.accept(new GalPacket(ROOM_PART,room.pos(),room.face(),room.id(),serial,header+offset,
                    Arrays.copyOfRange(body,offset,Math.min(offset+GalPacket.LIMIT,body.length))));
        }
    }
    static final class Incoming {
        final int serial,seq;
        final StoryState state;
        private final ByteArrayOutputStream buffer=new ByteArrayOutputStream();
        private String header;
        Incoming(int serial,int seq,StoryState state){this.serial=serial;this.seq=seq;this.state=state;}
        RoomBookmark add(GalPacket p){
            String[] fields=p.text().split(" ",-1);
            if(p.value()!=serial||fields.length!=3)throw new IllegalArgumentException();
            int n=Integer.parseInt(fields[0]),offset=Integer.parseInt(fields[2]);
            if(n<=0||n>MAX||offset!=buffer.size()||offset>=n||fields[1].length()!=64||
                    p.data().length!=Math.min(GalPacket.LIMIT,n-offset))throw new IllegalArgumentException();
            String key=n+" "+fields[1];
            if(header==null)header=key;
            if(!header.equals(key))throw new IllegalArgumentException();
            buffer.writeBytes(p.data());
            if(buffer.size()<n)return null;
            byte[] data=buffer.toByteArray();
            if(!hash(data).equals(fields[1]))throw new IllegalArgumentException("房间书签校验失败");
            return new RoomBookmark(state,data);
        }
    }

    // KAGEnv serializes dictionaries as TJS literals. Only accept its passive
    // value grammar before handing a bookmark to the local game loader.
    private static final class Literal {
        private static final Pattern NUMBER=Pattern.compile("[-+]?(?:0[xX][0-9a-fA-F]+(?:\\.[0-9a-fA-F]+)?[pP][-+]?[0-9]+|[0-9]+(?:\\.[0-9]+)?(?:[eE][-+]?[0-9]+)?)");
        final String s;
        int at;
        Literal(String text){s=text;}
        void check(){
            if(!s.startsWith("(const) %["))fail();
            value(0);space();
            if(at!=s.length())fail();
        }
        void space(){
            while(at<s.length()&&" \t\r\n".indexOf(s.charAt(at))>=0)at++;
        }
        boolean eat(String str){
            space();
            if(!s.startsWith(str,at))return false;
            at+=str.length();return true;
        }
        void expect(String str){if(!eat(str))fail();}
        void string(){
            expect("\"");
            while(at<s.length()){
                char c=s.charAt(at++);
                if(c=='"')return;
                if(c=='\\')at++;
                else if(c<32)fail();
            }
            fail();
        }
        void number(){
            space();
            var m=NUMBER.matcher(s).region(at,s.length());
            if(!m.lookingAt()||m.end()-at>96)fail();
            at=m.end();
        }
        void value(int level){
            if(level>80)fail();
            if(eat("(const)")){
                boolean dict=eat("%");
                expect("[");
                if(!eat("]")){
                    do{
                        if(dict){string();expect("=>");}
                        value(level+1);
                    }while(eat(","));
                    expect("]");
                }
            }else if(eat("void"))return;
            else if(s.startsWith("\"",at))string();
            else{
                number();
                if(eat("/*")){number();expect("*/");}
            }
        }
        void fail(){throw new IllegalArgumentException("不支持的存档数据，位置 "+at);}
    }
}
