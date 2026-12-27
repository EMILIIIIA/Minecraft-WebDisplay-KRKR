package krkrcraft.test;

import net.montoyo.wd.gal.StoryState;
import com.cinemamod.mcef.MCEF;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;
import net.montoyo.wd.entity.ScreenBlockEntity;
import net.montoyo.wd.gal.GalMenu;
import net.montoyo.wd.utilities.browser.WDClientBrowser;
import net.montoyo.wd.utilities.data.BlockSide;

import java.io.*;
import java.nio.file.*;

final class GalPeer {
    private static final boolean HOST="host".equals(System.getProperty("wdtest.peer"));
    private static final Path DIR=Path.of(System.getProperty("wdtest.signals"));
    private static final BlockSide FACE=BlockSide.SOUTH;
    private static void log(String str){System.out.println("WD_TEST PEER "+str);}
    private static void check(boolean b,String msg){if(!b)throw new AssertionError(msg);}
    private static boolean sent(String s){return Files.isRegularFile(DIR.resolve(s));}
    private static void signal(String key)throws IOException{Files.writeString(DIR.resolve(key),"ok");}
    private static boolean click(Minecraft mc,String text){
        for(var w:mc.screen.children())if(w instanceof Button b&&b.active&&text.equals(b.getMessage().getString())){b.onPress();return true;}
        return false;
    }
    // Inspect decoded Gal protocol events in the isolated test channel only.
    // No payload content is written to disk by the counter.
    private static final class Protocol extends io.netty.channel.ChannelDuplexHandler {
        final java.util.Map<String,Integer> counts=new java.util.TreeMap<>();
        int maxState,maxAction;
        volatile int restored,caught,saved,failed,captures;
        long active,load,ack;
        int tail,bytes;
        boolean unexpected;
        private synchronized void watch(Object payload,boolean inbound){
            if(!(payload instanceof net.montoyo.wd.gal.GalPacket p))return;
            counts.merge((inbound?"rx-":"tx-")+p.op(),1,Integer::sum);
            if(p.op()==net.montoyo.wd.gal.GalPacket.Op.STATE){
                maxState=Math.max(maxState,p.data().length);
                if(inbound||!p.text().matches("[0-9]{1,10}")||p.data().length==0||p.data().length>8192)unexpected=true;
            }else{
                switch(p.op()){
                    case READY -> {if(p.value()==2)active=System.nanoTime();}
                    case LOAD_ROOM, HOT_LOAD -> {load=System.nanoTime();bytes=0;tail=0;}
                    case POINTER, POINTER_ACK -> {
                        boolean dispatch=p.op()==net.montoyo.wd.gal.GalPacket.Op.POINTER;
                        if(inbound!=dispatch||p.data().length==0||p.data().length>8192)unexpected=true;
                        if(dispatch&&load>0)tail++;
                        log("protocol "+p.op()+" "+p.value()+" "+p.text());
                    }
                    case INPUT -> {
                        boolean click=p.text().startsWith("CLICK,");
                        if(inbound||p.data().length>8192||click!=(p.data().length>0))unexpected=true;
                        log("protocol INPUT "+p.value());
                    }
                    case MENU_INPUT, ALIGN_PAGE, RETRY_JUMP -> {
                        if(!inbound||p.data().length==0||p.data().length>8192)unexpected=true;
                    }
                    case ROOM_PART -> {if(inbound)bytes+=p.data().length;else saved++;}
                    case ROOM_OK -> {restored++;ack=System.nanoTime();}
                    case ROOM_FAIL -> failed++;
                    case APPLY -> {if(load>0)tail++;}
                    case CAUGHT_UP -> {
                        caught++;long now=System.nanoTime();
                        log("TIMING seq="+p.value()+" activeMs="+(active==0?-1:(now-active)/1000000)+" downloadAndBootMs="+(load==0?-1:(ack-load)/1000000)+
                            " tailMs="+((now-ack)/1000000)+" actions="+tail+" bytes="+bytes);
                        load=0;
                    }
                    case CAPTURE_ROOM -> captures++;
                    case SKIP_MOVIE -> {if(!inbound||p.data().length>8192||!p.text().isEmpty())unexpected=true;}
                    case ENTER -> {}
                    default -> {if(p.data().length>0)unexpected=true;}
                }
                if(p.op()==net.montoyo.wd.gal.GalPacket.Op.APPLY)
                    maxAction=Math.max(maxAction,p.text().getBytes(java.nio.charset.StandardCharsets.UTF_8).length);
            }
        }
        @Override public void channelRead(io.netty.channel.ChannelHandlerContext ctx,Object msg)throws Exception{
            if(msg instanceof net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket p)watch(p.payload(),true);
            super.channelRead(ctx,msg);
        }
        @Override public void write(io.netty.channel.ChannelHandlerContext ctx,Object msg,io.netty.channel.ChannelPromise promise)throws Exception{
            if(msg instanceof net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket p)watch(p.payload(),false);
            super.write(ctx,msg,promise);
        }
        synchronized void verify(){
            log("PROTOCOL "+counts+" maxStateBytes="+maxState+" maxApplyBytes="+maxAction);
            check(!unexpected&&restored>=1&&caught>=1&&failed==0&&counts.containsKey("tx-STATE")&&
                    !counts.containsKey("rx-CHUNK")&&!counts.containsKey("tx-CHUNK")&&maxAction<=48,"unexpected game traffic");
        }
    }
    private final Protocol protocol=new Protocol();
    private int option;
    private String target;
    private int stage,ticks;
    private String first;
    private net.minecraft.world.phys.Vec3 origin;
    private boolean skipped;
    private volatile boolean isolated,verified;
    private void checkSpace(boolean seed){
        String script="""
            (async()=>{
                const id=Module._saveSpaceId;
                if(!/^wdkrkr-room-[0-9a-f-]{36}-[0-9a-f]{64}$/.test(id)){document.title='space/invalid';return;}
                const db=await new Promise((resolve,reject)=>{
                    const req=indexedDB.open('krkr2-space-wdkrkr-'+id.slice(-64),1);
                    req.onupgradeneeded=()=>req.result.createObjectStore('files');
                    req.onsuccess=()=>resolve(req.result);req.onerror=reject;
                });
                const seed=SEED;
                const tx=db.transaction('files',seed?'readwrite':'readonly');
                const files=tx.objectStore('files');
                if(seed)files.put('personal-only','/savedata/test.ksd');
                const value=files.get('/savedata/test.ksd');
                const count=files.count();
                tx.oncomplete=()=>{
                    const clean=count.result===1&&value.result==='personal-only'&&!FS.analyzePath('/savedata/test.ksd').exists;
                    db.close();document.title='space/'+(clean?(seed?'seeded':'isolated'):'failed');
                };
            })()
            """;
        browser.executeJavaScript(script.replace("SEED",Boolean.toString(seed)),browser.getURL(),0);
    }
    private void move(Minecraft mc,boolean back){
        var session=mc.getSingleplayerServer();
        var id=mc.player.getUUID();
        var dest=back?origin:origin.add(option==1?56:72,0,0);
        session.execute(()->session.getPlayerList().getPlayer(id).teleportTo(dest.x,dest.y,dest.z));
    }
    private volatile String runtime="";
    private WDClientBrowser browser;
    private static void snap(Minecraft mc,String name){
        Screenshot.grab(mc.gameDirectory,name+".png",mc.getMainRenderTarget(),msg->{});
    }
    private boolean match(String name,StoryState state)throws Exception{
        Path mine=DIR.resolve(name+(HOST?".host":".guest"));
        Path other=DIR.resolve(name+(HOST?".guest":".host"));
        if(!Files.exists(mine)){
            Path tmp=mine.resolveSibling(mine.getFileName()+".tmp");
            Files.writeString(tmp,state.toString());
            Files.move(tmp,mine);
            log(name+" "+state.position()+" "+state.choices());
        }
        if(!Files.exists(other))return false;
        check(Files.readString(other).equals(state.toString()),"divergence at "+name+" "+state);
        return true;
    }
    private void tap(int x,int y){
        browser.sendMouseMove(x,y);
        browser.sendMousePress(x,y,0);
        browser.sendMouseRelease(x,y,0);
    }
    boolean step(Minecraft mc,ScreenBlockEntity panel)throws Exception {
        ticks++;
        var tile=mc.level.getBlockEntity(panel.getBlockPos());
        if(tile instanceof ScreenBlockEntity current)panel=current;
        var data=panel.getScreen(FACE);
        if(data==null&&(stage<14||stage>15))return false;
        StoryState s=browser==null?null:browser.storyState;
        if(ticks%160==0)log("stage="+stage+" state="+(s==null?runtime:s.position()));
        if(stage==0){
            option=Integer.parseInt(Files.readString(DIR.resolve("option")).trim());
            target=option==1?"*001_01A":"*001_01B";
            mc.getConnection().getConnection().channel().pipeline().addBefore("packet_handler","wd_test_gal",protocol);
            mc.player.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES,
                    net.montoyo.wd.compat.ScreenSpace.center(panel.getBlockPos(),FACE,data));
            MCEF.getClient().addDisplayHandler(new org.cef.handler.CefDisplayHandlerAdapter(){
                @Override public void onTitleChange(org.cef.browser.CefBrowser b,String title){
                    if(title.startsWith("local/"))runtime=title;
                    if(title.startsWith("space/")){
                        log(title);
                        if(title.equals("space/seeded"))isolated=true;
                        if(title.equals("space/isolated"))verified=true;
                    }
                }
            });
            if(!HOST){
                signal("joined");stage=30;ticks=0;return false;
            }
        }else if(stage==30){
            if(!(data.browser instanceof WDClientBrowser wd)||wd.gameInput==null)return false;
            if(browser!=wd){browser=wd;log("late VM");return false;}
            if(protocol.caught==0||s==null||!s.voting())return false;
            check(protocol.restored==1,"late join used full replay");
            stage=10;ticks=0;return false;
        }else if(stage==1){
            if(ticks<20)return false;
            if(HOST)mc.setScreen(new GalMenu(null,panel,FACE));
        }else if(stage==2){
            if(HOST&&!click(mc,"启动"))return false;
        }else if(stage==3){
            if(!(data.browser instanceof WDClientBrowser wd)||wd.gameInput==null)return false;
            browser=wd;
            log("local game browser");
        }else if(stage==4){
            if(ticks%20==0)browser.executeJavaScript("""
                document.title='local/'+typeof WebAssembly.promising+'/'+crossOriginIsolated+'/'+typeof FS+'/'+(typeof FS==='object'?FS.readdir('/savedata').length:0)+'/'+typeof WDStory;
                """,browser.getURL(),0);
            if(!skipped&&s!=null&&s.mode()==StoryState.Mode.INTRO){
                if(HOST&&ticks%20==0){tap(310,146);skipped=true;}
            }
            if(s==null||s.mode()!=StoryState.Mode.STOP||!s.storage().equals("title.ks"))return false;
            log("OK "+runtime+" "+java.net.URI.create(browser.getURL()).getAuthority());
            check(runtime.startsWith("local/function/true/object/")&&Integer.parseInt(runtime.split("/")[4])>=7,"independent JSPI + saves");
            checkSpace(true);
            snap(mc,"local-title");
        }else if(stage==5){
            if(ticks<35||!isolated)return false;
            if(HOST)tap(52,125);
        }else if(stage==6){
            if(ticks%200==0&&HOST&&s.mode()==StoryState.Mode.STOP)tap(52,125);
            if(s.mode()!=StoryState.Mode.WAIT)return false;
            first=s.dialogue();
            snap(mc,"local-wait");
        }else if(stage==7){
            if(ticks<18)return false;
            if(HOST)tap(295,240);
        }else if(stage==8){
            if(s.mode()!=StoryState.Mode.WAIT||s.dialogue().equals(first))return false;
            first=s.dialogue();
        }else if(stage==9){
            if(ticks<22)return false;
            if(HOST)browser.sendKeyPress(341,0,2);
        }else if(stage==10){
            if(!s.voting())return false;
            if(HOST&&!sent("ready")&&protocol.captures>=2&&protocol.saved>=2)signal("ready");
            if(!match("branch",s))return false;
            check(s.choices().size()==2&&s.choices().get(0).text().equals("实话实说")&&s.choices().get(1).text().equals("糊弄过去"),"branch text");
            check(s.choices().get(option-1).target().equals(target),"unexpected option mapping");
            if(HOST)browser.sendKeyRelease(341,0,0);
        }else if(stage==11){
            if(ticks<22)return false;
            snap(mc,"local-vote");
            if(!GalTest.vote(mc,option))return false;
            log("OK cast #"+option);
        }else if(stage==12){
            if(ticks<32||s.mode()!=StoryState.Mode.WAIT||s.dialogue().equals(first)||!match("after",s))return false;
            check(s.chart().endsWith(target),"expected "+target+" actual "+s.chart());
            snap(mc,"local-after");
            first=s.dialogue();
            log("OK same dialogue after branch");
        }else if(stage==13){
            if(ticks<30)return false;
            if(HOST){
                origin=mc.player.position();
                move(mc,false);
            }
        }else if(stage==14){
            if(HOST){
                if(!browser.hasClosed())return false;
                log("OK initiating player left, local VM closed");
                signal("away");
            }else{
                if(!sent("away"))return false;
                if(s==null||s.mode()!=StoryState.Mode.WAIT)throw new AssertionError("other VM stopped");
                tap(295,240);
            }
        }else if(stage==15){
            if(HOST){
                if(!sent("continued"))return false;
                move(mc,true);
            }else{
                if(s.mode()!=StoryState.Mode.WAIT||s.dialogue().equals(first))return false;
                log("OK remaining peer advances "+s.position());
                Files.writeString(DIR.resolve("next-line"),s.dialogue());
                signal("continued");
            }
        }else if(stage==16){
            if(HOST){
                if(!(data.browser instanceof WDClientBrowser wd)||wd.gameInput==null)return false;
                if(browser!=wd){browser=wd;log("new VM for replay");return false;}
                if(s==null||s.mode()!=StoryState.Mode.WAIT||!s.dialogue().equals(Files.readString(DIR.resolve("next-line"))))return false;
            }
            if(HOST&&protocol.caught==0)return false;
            if(!match("rejoin",s))return false;
            check(s.chart().endsWith(target),"replay chose the wrong route");
            if(HOST)checkSpace(false);
            snap(mc,"local-rejoin");
            log("OK replay matched");
        }else if(stage==17){
            if(ticks<30||HOST&&!verified)return false;
            if(HOST&&option==2){
                if(ticks<635)return false;
                check(protocol.captures>=4,"periodic bookmark missing");
                log("OK periodic bookmark");
            }
            if(HOST)mc.setScreen(new GalMenu(null,panel,FACE));
        }else if(stage==18){
            if(HOST){
                if(!click(mc,"停止游戏"))return false;
                mc.setScreen(null);
            }
        }else if(stage==19&&option==2){
            if(!browser.hasClosed()||ticks<20)return false;
            if(HOST)mc.setScreen(new GalMenu(null,panel,FACE));
        }else if(stage==20){
            if(HOST&&!click(mc,"继续"))return false;
        }else if(stage==21){
            if(!(data.browser instanceof WDClientBrowser wd)||wd.gameInput==null)return false;
            if(browser!=wd){browser=wd;return false;}
            if(s==null||protocol.caught<2||s.mode()!=StoryState.Mode.WAIT)return false;
            check(s.dialogue().equals(Files.readString(DIR.resolve("next-line")))&&s.chart().endsWith(target),"stale continue state");
            if(!match("continue",s))return false;
            log("OK manual continue from periodic bookmark");
            if(HOST)mc.setScreen(new GalMenu(null,panel,FACE));
        }else if(stage==22){
            if(HOST){
                if(ticks<20||!click(mc,"停止游戏"))return false;
                mc.setScreen(null);
            }
        }else{
            if(!browser.hasClosed()||ticks<18)return false;
            protocol.verify();
            if(!HOST)signal("exit");
            log("OK stopped with browser close");
            return true;
        }
        ticks=0;stage++;
        log("stage "+stage);
        return false;
    }
}
