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

import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.core.BlockPos;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.client.event.ClientTickEvent;

@Mod(value="wdtest",dist=Dist.CLIENT)
public final class Peer {
    private static final String PH=System.getProperty("wdtest.round");
    private static final boolean RESUME=!"1".equals(PH);
    private static final String SUFFIX="2".equals(PH)?"":"-"+PH;
    private static final String ROLE=System.getProperty("wdtest.peer");
    private static final boolean HOST="host".equals(System.getProperty("wdtest.peer"));
    private static final Path DIR=Path.of(System.getProperty("wdtest.signals"));
    private static final BlockSide FACE=BlockSide.SOUTH;
    private static void log(String str){System.out.println("WD_TEST "+System.currentTimeMillis()+" "+str);}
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
        volatile String error;
        volatile boolean complete;
        volatile long transferred;
        long t0,enter;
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
                    case ROOM_FAIL -> {failed++;error=p.text();}
                    case APPLY -> {if(load>0)tail++;}
                    case CAUGHT_UP -> {
                        caught++;long now=System.nanoTime();
                        log("TIMING seq="+p.value()+" activeMs="+(active==0?-1:(now-active)/1000000)+" downloadAndBootMs="+(load==0?-1:(ack-load)/1000000)+
                            " tailMs="+((now-ack)/1000000)+" actions="+tail+" bytes="+bytes);
                        load=0;
                    }
                    case CAPTURE_ROOM -> captures++;
                    case ERROR -> error=p.text();
                    case INFO -> log("info "+p.text());
                    case SKIP_MOVIE -> {if(!inbound||p.data().length>8192||!p.text().isEmpty())unexpected=true;}
                    case ENTER -> {enter=System.nanoTime();log("ENTER");}
                    case UPLOAD,DOWNLOAD -> {if(!inbound){t0=System.nanoTime();log("request "+p.op());}}
                    case CHUNK -> {
                        if(HOST==inbound || p.value()*24576L!=transferred)unexpected=true;
                        transferred+=p.data().length;
                        if(p.value()%10000==0)log("chunk "+p.value()+" total="+transferred);
                    }
                    case COMPLETE -> {
                        log("complete "+p.text()+" bytes="+transferred+" durationMs="+(System.nanoTime()-t0)/1000000);
                        complete=true;
                    }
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
            check(!unexpected&&failed==0&&counts.containsKey("tx-STATE")&&maxAction<=48,"unexpected game traffic");
            if(RESUME)check(restored==1&&caught>=1&&transferred==0&&!counts.containsKey("tx-DOWNLOAD")&&!counts.containsKey("tx-UPLOAD"),"did not restore locally");
            else check(complete&&transferred==Long.parseLong(Peer.read("length"))&&counts.getOrDefault(HOST?"tx-UPLOAD":"tx-DOWNLOAD",0)==1,"transfer failed");
        }
    }
    private final Protocol protocol=new Protocol();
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
    static boolean vote(Minecraft mc,int index){
        try{
            var field=mc.gui.getChat().getClass().getDeclaredField("allMessages");
            field.setAccessible(true);
            for(var row:(java.util.List<?>)field.get(mc.gui.getChat())){
                var msg=(net.minecraft.client.GuiMessage)row;
                for(var choice:msg.content().getSiblings()){
                    var event=choice.getStyle().getClickEvent();
                    if(event!=null&&event.getValue().startsWith("/wdvote ")&&event.getValue().endsWith(" "+index)){
                        mc.getConnection().sendCommand(event.getValue().substring(1));return true;
                    }
                }
            }
        }catch(ReflectiveOperationException ex){throw new RuntimeException(ex);}
        return false;
    }
    static String read(String name){
        try{return Files.readString(DIR.resolve(name)).trim();}
        catch(IOException ex){throw new UncheckedIOException(ex);}
    }
    private int stage,ticks;
    private boolean done,shot;
    private String first;
    private long boot=System.nanoTime();
    private int lastPct=-1;
    public Peer(){
        NeoForge.EVENT_BUS.addListener(this::tick);
    }
    void progress(Minecraft mc)throws Exception {
        var bars=mc.gui.getBossOverlay();
        var field=bars.getClass().getDeclaredField("events");
        field.setAccessible(true);
        for(var value:((java.util.Map<?,?>)field.get(bars)).values()){
            var event=(net.minecraft.world.BossEvent)value;
            var label=event.getName().getString();
            if(!label.startsWith(HOST?"上传":"下载"))continue;
            int pct=(int)(event.getProgress()*100);
            if(pct/10>lastPct/10||lastPct<0){log("boss "+label);lastPct=pct;}
            if(!shot&&pct>=45&&pct<100){snap(mc,ROLE+"-transfer");shot=true;}
        }
    }
    void finish(Minecraft mc,boolean ok) {
        done=true;
        log(ok?"PASS":"FAIL stage="+stage);
        try{Files.writeString(Path.of("wdtest.result"),ok?"PASS":"FAIL");signal((ok?"pass-":"fail-")+ROLE+"-"+PH);}
        catch(IOException ex){ex.printStackTrace();}
        mc.stop();
    }
    void tick(ClientTickEvent.Post event){
        if(done)return;
        Minecraft mc=Minecraft.getInstance();
        try{
            check((System.nanoTime()-boot)<1100000000000L&&!sent("abort-"+PH),"timeout or abort");
            check(protocol.error==null,"server error "+protocol.error);
            if(ticks++%300==299)log("waiting stage="+stage+" screen="+mc.screen+" state="+(browser==null?null:browser.storyState));
            if(stage==0){
                if(!(mc.screen instanceof TitleScreen)||!MCEF.isInitialized()||mc.getOverlay()!=null)return;
                int port=Integer.parseInt(read("port"));
                var entry=new ServerData("local","127.0.0.1:"+port,ServerData.Type.LAN);
                ConnectScreen.startConnecting(mc.screen,mc,new ServerAddress("127.0.0.1",port),entry,false,null);
                stage++;ticks=0;return;
            }
            if(stage==22){
                if(mc.level!=null||!browser.hasClosed())return;
                log("server disconnected active peer, browser closed");
                mc.setScreen(new TitleScreen());
                stage=21;ticks=0;return;
            }
            if(stage==21){
                if(ticks<60 || !browser.hasClosed())return;
                log("disconnected, browser closed before title quit");
                finish(mc,true);return;
            }
            if(mc.player==null||mc.level==null||mc.getConnection()==null)return;
            if(stage==1){
                check(mc.getSingleplayerServer()==null,"unexpected integrated server");
                mc.getConnection().getConnection().channel().pipeline().addBefore("packet_handler","wd_test_gal",protocol);
                log("joined "+mc.player.getName().getString()+" pid="+ProcessHandle.current().pid());
                stage++;ticks=0;return;
            }
            if(!sent("wall-"+PH)||(!HOST&&!sent("guest-"+PH)))return;
            var wall=BlockPos.of(Long.parseLong(read("wall")));
            if(!(mc.level.getBlockEntity(wall) instanceof ScreenBlockEntity panel))return;
            var data=panel.getScreen(FACE);
            if(data==null)return;
            // Keep the test camera on the target when the other MC window has focus.
            if(stage>=3 && mc.screen==null && ticks%5==0)
                mc.player.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES,
                    net.montoyo.wd.compat.ScreenSpace.center(wall,FACE,data));
            if(!RESUME&&!protocol.complete&&ticks%3==0)progress(mc);
            var s=browser==null?null:browser.storyState;
            switch(stage){
                case 2 -> {
                    if(ticks<20||mc.getOverlay()!=null||mc.screen!=null)return;
                    mc.player.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES,
                        net.montoyo.wd.compat.ScreenSpace.center(wall,FACE,data));
                    if(!HOST){signal("at-screen-"+PH);stage=7;ticks=0;return;}
                    mc.setScreen(new GalMenu(null,panel,FACE));
                    if(RESUME){stage=6;ticks=0;return;}
                }
                case 3 -> {if(!click(mc,"本机上传"))return;}
                case 4 -> {if(!click(mc,"上传"))return;}
                case 5 -> {
                    if(!protocol.complete||!click(mc,"服务器游戏"))return;
                    signal("uploaded");
                }
                case 6 -> {
                    if(!sent("at-screen-"+PH)||ticks<30)return;
                    if(!click(mc,RESUME?"继续":"启动"))return;
                    log(RESUME?"click continue":"click start");
                }
                case 7 -> {
                    if(!(data.browser instanceof WDClientBrowser wd)||wd.gameInput==null)return;
                    browser=wd;
                    if(RESUME){stage=17;ticks=0;return;}
                }
                case 8 -> {
                    if(s==null||s.mode()!=StoryState.Mode.STOP||!s.storage().equals("title.ks"))return;
                    if(!match("title",s))return;
                }
                case 9 -> {
                    if(ticks<35)return;
                    if(HOST)tap(52,125);
                }
                case 10 -> {
                    if(s==null||s.mode()!=StoryState.Mode.WAIT||!match("first",s))return;
                    first=s.dialogue();
                }
                case 11 -> {
                    if(ticks<25)return;
                    if(HOST)tap(295,240);
                }
                case 12 -> {
                    if(s==null||s.mode()!=StoryState.Mode.WAIT||s.dialogue().equals(first)||!match("second",s))return;
                    first=s.dialogue();
                }
                case 13 -> {
                    if(ticks<26)return;
                    if(HOST)browser.sendKeyPress(341,0,2);
                }
                case 14 -> {
                    if(s==null||!s.voting()||!match("branch",s))return;
                    if(HOST)browser.sendKeyRelease(341,0,0);
                    check(s.choices().size()==2&&s.choices().getFirst().text().equals("实话实说"),"ballot mismatch");
                }
                case 15 -> {
                    if(ticks<28||!vote(mc,1))return;
                    log("vote #1");
                    snap(mc,"ballot");
                }
                case 16 -> {
                    if(ticks<36||s==null||s.mode()!=StoryState.Mode.WAIT||s.dialogue().equals(first)||!match("saved",s))return;
                    check(s.chart().endsWith("*001_01A"),"branch mismatch "+s);
                    snap(mc,"before-restart");
                    stage=20;ticks=0;return;
                }
                case 17 -> {
                    if(protocol.caught<1||s==null||s.mode()!=StoryState.Mode.WAIT||!match("restored"+SUFFIX,s))return;
                    String checkpoint=switch(PH){
                        case "2" -> "saved.host";
                        case "3" -> "next.host";
                        case "4" -> "next-3.host";
                        default -> throw new IllegalStateException("Unexpected phase "+PH);
                    };
                    check(s.toString().equals(read(checkpoint)),"save mismatch "+s);
                    first=s.dialogue();
                    log("restored same state after restart");
                    snap(mc,"after-restart"+SUFFIX);
                    if("4".equals(PH)){stage=20;ticks=0;return;}
                }
                case 18 -> {
                    if(ticks<40)return;
                    if(!HOST)tap(295,240);
                }
                case 19 -> {
                    if(s==null||s.mode()!=StoryState.Mode.WAIT||first.equals(s.dialogue())||!match("next"+SUFFIX,s))return;
                    check(s.chart().endsWith("*001_01A"),"route changed");
                    snap(mc,"next-line"+SUFFIX);
                }
                case 20 -> {
                    if("3".equals(PH)){
                        if(ticks<680)return;
                        check(!HOST||protocol.saved>0,"missing periodic save");
                        check(read("next-3.host").equals(s.toString()),"progress changed before halt");
                        protocol.verify();
                        stage=22;ticks=0;
                        signal("online-"+ROLE);
                        return;
                    }
                    if(ticks<80)return;
                    if(!RESUME)check(lastPct>=80,"missing Boss bar");
                    protocol.verify();
                    if(Boolean.getBoolean("wdtest.quitInWorld")){finish(mc,true);return;}
                    stage=21;ticks=0;
                    mc.level.disconnect();
                    mc.disconnect();
                    mc.setScreen(new TitleScreen());
                    return;
                }
                default -> throw new IllegalStateException();
            }
            stage++;ticks=0;
            log("stage "+stage);
        }catch(Throwable t){t.printStackTrace();finish(mc,false);}
    }
}
