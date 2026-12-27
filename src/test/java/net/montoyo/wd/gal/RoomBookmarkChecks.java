package net.montoyo.wd.gal;

import net.montoyo.wd.entity.ScreenRange;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.zip.DeflaterOutputStream;

/** Synthetic fixtures only. No game, browser, or Minecraft world required. */
public final class RoomBookmarkChecks {
    private static final String SAMPLE="(const) %[\"字\" => (const) [1, -2, 1.0, void, \"example\"]]";
    private static final String BASE="main.ks\t*event\t2\t3\t0\tWAIT\tp\t0\t0\t"+"0".repeat(64)+"\t";
    private static final StoryState WAIT=StoryState.parse(BASE);
    private static int count;
    private static void check(boolean value){
        if(!value)throw new AssertionError("case "+(count+1));
        count++;
    }
    private static void reject(Runnable action){
        try{action.run();}
        catch(IllegalArgumentException ok){count++;return;}
        throw new AssertionError("accepted invalid input in case "+(count+1));
    }
    private static byte[] encode(String text,boolean packed)throws Exception{
        byte[] raw=text.getBytes(StandardCharsets.UTF_16LE);
        ByteBuffer out=ByteBuffer.allocate(1024).order(ByteOrder.LITTLE_ENDIAN);
        out.putShort((short)160).putShort((short)90);
        if(packed){
            var bytes=new ByteArrayOutputStream();
            try(var z=new DeflaterOutputStream(bytes)){z.write(raw);}
            out.putShort((short)0xfefe).put((byte)2).putShort((short)0xfeff)
                    .putLong(bytes.size()).putLong(raw.length).put(bytes.toByteArray());
        }else out.putShort((short)0xfeff).put(raw);
        return Arrays.copyOf(out.array(),out.position());
    }
    private static byte[] altered(byte[] data,int offset,long n){
        return ByteBuffer.wrap(data.clone()).order(ByteOrder.LITTLE_ENDIAN).putLong(offset,n).array();
    }
    private static void invalid(byte[] data){reject(()->new RoomBookmark(WAIT,data));}
    private static void screenRangeChecks(){
        // Include pre-upgrade config values and the two edges of the retention band.
        check(ScreenRange.load(1,1,30)==42);
        check(ScreenRange.unload(1,1,30,32)==44);
        check(ScreenRange.load(4,3,42)==48);
        check(ScreenRange.load(3,4,42)==48);
        check(ScreenRange.unload(4,3,42,44)==50);
        check(ScreenRange.active(4,3,48*48,false,30,32));
        check(!ScreenRange.active(4,3,49*49,false,30,32));
        check(ScreenRange.active(4,3,50*50,true,30,32));
        check(!ScreenRange.active(4,3,50*50+0.01,true,30,32));
        check(ScreenRange.load(16,9,42)==72);
        check(ScreenRange.unload(16,9,42,44)==74);
        check(ScreenRange.audience(16,9)>74+Math.hypot(16,9)/2);
        check(ScreenRange.audience(2,2)==64);
        check(ScreenRange.load(4,3,56)==62);
        check(ScreenRange.unload(4,3,56,32)==64);
        check(ScreenRange.unload(4,3,56,65)==71);
    }
    private static void expectWait(VoteRound vote,List<UUID> voters,int from,int until){
        for(int t=from;t<until;t++){
            if(vote.tick(t,voters)!=VoteRound.Status.WAIT)
                throw new AssertionError("Voting ended early at "+t+", expected "+until);
        }
    }
    private static void voteChecks(){
        var a=new UUID(0,1);
        var b=new UUID(0,2);
        var owner=new UUID(0,3);
        var both=List.of(a,b);
        var vote=new VoteRound();
        vote.cast(a,1);
        vote.cast(b,1);
        vote.cast(a,2);
        vote.cast(b,1); // Identical command must not move B behind A.
        check(vote.tick(1,both)==VoteRound.Status.TALLY);
        check(vote.tally(2,owner,false).isEmpty());
        check(vote.tally(2,owner,true).orElseThrow().equals(new VoteRound.Result(1,1)));
        check(vote.tally(2,a,true).orElseThrow().option()==2);

        vote.saveFailed(1);
        vote.cast(b,2);
        expectWait(vote,both,2,41);
        check(vote.tick(41,both)==VoteRound.Status.TALLY);
        check(vote.tally(2,owner,false).orElseThrow().equals(new VoteRound.Result(2,2)));

        vote=new VoteRound();
        vote.cast(a,2);
        vote.cast(b,1);
        vote.suspend(a,0);
        expectWait(vote,List.of(b),1,200);
        check(vote.hasVote(a)&&vote.seconds()==30);
        check(vote.tick(200,both)==VoteRound.Status.TALLY);
        check(vote.tally(2,owner,false).isEmpty());

        vote=new VoteRound();
        vote.cast(a,2);
        vote.suspend(a,0);
        check(vote.tick(200,List.of(b))==VoteRound.Status.WAIT);
        check(!vote.hasVote(a));
        vote.cast(b,1);
        expectWait(vote,List.of(b),201,799);
        check(vote.tick(799,List.of(b))==VoteRound.Status.TALLY);
        check(vote.tally(2,owner,false).orElseThrow().equals(new VoteRound.Result(1,1)));

        vote=new VoteRound();
        expectWait(vote,both,1,600);
        check(vote.tick(600,both)==VoteRound.Status.REMIND);
        check(vote.seconds()==30);
    }
    public static void main(String[] args)throws Exception{
        voteChecks();
        var frames="3284@0x153e15,6856@0x379d1a,19431@0xa21285";
        check(WasmTrap.parse("TRAP:table:"+frames+":main").equals(new WasmTrap("table",frames,"main")));
        check(WasmTrap.parse("TRAP:signature::worker").equals(new WasmTrap("signature","","worker")));
        check(WasmTrap.parse("TRAP:unreachable:"+frames).thread().equals("unknown"));
        check(WasmTrap.parse("TRAP:table:"+frames).frames().equals(frames));
        var maxFrame="12345678@0x123456789ABC";
        var full=(maxFrame+",").repeat(7)+maxFrame;
        check(WasmTrap.parse("TRAP:signature:"+full+":worker").frames().equals(full));
        var unknown=new WasmTrap("other","","unknown");
        for(String invalid:new String[]{"TRAP","TRAP:table:https://example.invalid/","TRAP:table:1@0x1\nspoof",
                "TRAP:table:1@0x1:worker:main","TRAP:signature:123456789@0x0","TRAP:table:0@0x0,",
                "TRAP:table:"+"1@0x0,".repeat(8)+"1@0x0","TRAP:table:"+"9".repeat(256)})
            check(WasmTrap.parse(invalid).equals(unknown));
        screenRangeChecks();
        var toChoice=GalAction.parse("NEXT,0,0,0");
        var toScene=GalAction.parse("NEXT,0,0,1");
        check(toChoice.kind()==GalAction.Kind.NEXT && toChoice.arg()==0);
        check(toScene.kind()==GalAction.Kind.NEXT && toScene.arg()==1);
        check(!toChoice.equals(toScene)&&!toChoice.equals(GalAction.parse("FAST,0,0,0")));
        check(!toScene.keyboard()&&!toChoice.physical());
        reject(()->GalAction.parse("NEXT,0,0,2"));
        reject(()->GalAction.parse("NEXT,0,0,-1"));
        reject(()->GalAction.parse("NEXT,1,0,0"));
        reject(()->GalAction.parse("NEXT,0,128,0"));
        var press=GalAction.physical(GalAction.Kind.DOWN,335,284,2,true);
        check(GalAction.parse(press.wire()).equals(press));
        check(press.physical()&&press.repeated()&&press.modifiers()==2&&!press.release());
        check(GalAction.physical(GalAction.Kind.UP,335,284,0,false).release());
        byte[] plain=encode(SAMPLE,false), zip=encode(SAMPLE,true);
        for(byte[] b:new byte[][]{plain,zip}){
            var mark=new RoomBookmark(WAIT,b);
            check(SAMPLE.equals(RoomBookmark.text(mark.body())));
            invalid(Arrays.copyOf(b,b.length-1));
            invalid(Arrays.copyOf(b,b.length+1));
            byte[] bad=b.clone();bad[0]=bad[1]=0;invalid(bad);
        }
        byte[] mode=zip.clone();mode[6]=1;invalid(mode);
        byte[] bad=zip.clone();bad[bad.length-1]^=1;invalid(bad);
        invalid(altered(zip,9,-1));
        invalid(altered(zip,17,RoomBookmark.MAX+2L));
        invalid(altered(zip,17,21));
        invalid(altered(zip,17,SAMPLE.length()*2L-2));
        invalid(altered(zip,17,SAMPLE.length()*2L+2));
        invalid(altered(Arrays.copyOf(zip,zip.length+1),9,zip.length+1-25));
        invalid(encode(SAMPLE+" 1",true));
        invalid(encode("(const) %[\"a\" => someFunction()]",false));
        var pause=StoryState.parse(BASE.replace("WAIT","PAUSE"));
        check(pause.stable()&&!RoomBookmark.savable(pause));
        var notice=StoryState.parse(BASE.replace("WAIT\tp","PAUSE\twd-notice/info"));
        check(notice.notice()&&notice.clickable()&&!RoomBookmark.savable(notice));
        check(!pause.notice()&&!WAIT.notice());
        check(notice.overlay()&&!pause.overlay()&&!WAIT.overlay());
        check(!notice.acceptsClickFrom(pause)&&!pause.acceptsClickFrom(notice));
        check(!StoryState.parse(BASE.replace("WAIT\tp","MENU\twd-notice/info")).notice());
        check(!StoryState.parse(BASE.replace("WAIT\tp\t0","PAUSE\twd-notice/info\t1")).notice());
        check(!StoryState.parse(BASE.replace("WAIT\tp\t0\t0","PAUSE\twd-notice/info\t0\t1")).notice());
        reject(()->new RoomBookmark(pause,zip));
        reject(()->new RoomBookmark(StoryState.parse(BASE.replace("\tp\t0\t0\t","\tp\t0\t1\t")),plain));
        String select=BASE.replace("WAIT","CHOICE");
        reject(()->StoryState.parse(select));
        var choice=StoryState.parse(select+"\tA\tstory.ks\t*a\tB\tstory.ks\t*b");
        check(!choice.notice());
        check(choice.choices().size()==2 && RoomBookmark.savable(choice));
        check(StoryState.parse(new String(choice.wire(),StandardCharsets.UTF_8)).equals(choice));
        String opening=BASE.replace("WAIT\tp","RUN\tsysmovie");
        var film=StoryState.parse(opening);
        check(film.movie() && !film.stable());
        check(film.sameMovie(StoryState.parse(new String(film.wire(),StandardCharsets.UTF_8))));
        check(!film.sameMovie(null) && !film.sameMovie(WAIT) && !film.sameMovie(choice));
        check(!film.sameMovie(StoryState.parse(opening.replace("main.ks","other.ks"))));
        check(!film.sameMovie(StoryState.parse(opening.replace("*event","*later"))));
        check(!film.sameMovie(StoryState.parse(opening.replace("\t2\t3\t","\t2\t4\t"))));
        check(!film.sameMovie(StoryState.parse(opening.replace("\t0\tRUN","\t1\tRUN"))));
        check(!StoryState.parse(opening.replace("RUN","STOP")).movie());
        check(!StoryState.parse(opening.replace("sysmovie","wait")).movie());
        check(!StoryState.parse(opening.replace("RUN\tsysmovie","INTRO\twbl")).movie());
        var budget=new RecoveryBudget();
        check(budget.allow(7,0));
        check(!budget.allow(7,1));
        check(budget.allow(8,2));
        check(!budget.allow(9,3));
        check(budget.allow(9,121_000_000_000L));
        var root=java.nio.file.Files.createTempDirectory("wd-recovery-test-");
        try{
            String key="test/one";
            var saved=new RoomBookmark(WAIT,plain);
            var branch=new RoomBookmark(choice,zip);
            var legacy=new RecoveryStore.Entry(0,0,saved,0);
            var shelf=new RecoveryStore(root,key,legacy);
            check(shelf.current()==legacy);
            var one=shelf.save(branch,0);
            var voted=shelf.save(branch,2);
            var restarted=new RecoveryStore(root,key,null);
            check(restarted.current().result()==2);
            check(restarted.current().mark().state().equals(choice));
            check(restarted.find("1").result()==0);
            check(restarted.find("0").mark().state().equals(WAIT));
            shelf.pin("manual",voted);
            shelf.confirm(branch);
            for(int i=0;i<5;i++)shelf.save(saved,0);
            restarted=new RecoveryStore(root,key,null);
            check(restarted.current().id()==7);
            check(restarted.find("1").mark().state().equals(choice));
            check(restarted.labels(restarted.find("2")).contains("手动"));
            check(restarted.labels(restarted.find("2")).contains("已读回"));
            var dir=root.resolve(RoomBookmark.hash(key.getBytes(StandardCharsets.UTF_8)));
            var latest=dir.resolve("1.wdr");
            byte[] wrong=java.nio.file.Files.readAllBytes(latest);
            wrong[wrong.length-1]^=4;
            java.nio.file.Files.write(latest,wrong);
            java.nio.file.Files.write(dir.resolve("2.new"),new byte[]{1});
            restarted=new RecoveryStore(root,key,null);
            check(restarted.damaged());
            check(restarted.current().id()==6);
            check(restarted.find("7")==null);
            restarted.rollback(restarted.find("1"));
            restarted=new RecoveryStore(root,key,null);
            check(restarted.current().result()==0);
            check(restarted.current().mark().state().equals(choice));
            check(restarted.labels(restarted.find("6")).contains("回退前"));
            check(new RecoveryStore(root,"other",null).current()==null);
        }finally{
            try(var paths=java.nio.file.Files.walk(root)){
                for(var path:paths.sorted(java.util.Comparator.reverseOrder()).toList())java.nio.file.Files.delete(path);
            }
        }
        System.out.println("Room bookmark and story checks passed: "+count);
    }
}
