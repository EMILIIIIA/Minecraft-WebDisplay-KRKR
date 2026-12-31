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
import static org.lwjgl.glfw.GLFW.*;

@Mod(value="wdtest",dist=Dist.CLIENT)
public final class Peer {
    private static final String PH=System.getProperty("wdtest.round");
    private static final boolean RESUME=!"1".equals(PH);
    private static final String SUFFIX="2".equals(PH)?"":"-"+PH;
    private static final String ROLE=System.getProperty("wdtest.peer");
    private static final boolean HOST="host".equals(System.getProperty("wdtest.peer"));
    private static final boolean TRIO=Boolean.getBoolean("wdtest.trio");
    private static final Path DIR=Path.of(System.getProperty("wdtest.signals"));
    private static final BlockSide FACE=BlockSide.SOUTH;
    // The opt-in soak watchdog is local test configuration, never a room setting.
    private static long timeoutNanos(){
        if(!TRIO||!sent("duration-minutes"))return 3_200_000_000_000L;
        try{
            int n=Integer.parseInt(Files.readString(DIR.resolve("duration-minutes")).trim());
            check(n>=52&&n<=240,"invalid soak duration");
            return (n+2)*60_000_000_000L;
        }catch(IOException e){throw new IllegalStateException(e);}
    }
    private static final long TIMEOUT_NANOS=timeoutNanos();
    private static void log(String str){System.out.println("WD_TEST "+System.currentTimeMillis()+" "+str);}
    private static void check(boolean b,String msg){if(!b)throw new AssertionError(msg);}
    private static boolean sent(String s){return Files.isRegularFile(DIR.resolve(s));}
    private static void signal(String key)throws IOException{Files.writeString(DIR.resolve(key),"ok");}
    private static boolean click(Minecraft mc,String text){
        if(mc.screen==null)return false;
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
        private static final String LAYOUT_CAP="dialogue-layout-1";
        private boolean layoutPeer,layoutServer;
        private boolean frame(String text,boolean optional){
            if(!text.matches("[1-9][0-9]{0,9}(,[0-9]{1,5}){0,6}"))return false;
            var f=text.split(",");
            if(f.length==1)return optional;
            if(f.length!=7)return false;
            int w=Integer.parseInt(f[1]),h=Integer.parseInt(f[2]),mw=Integer.parseInt(f[3]),mh=Integer.parseInt(f[4]);
            return w<=16384&&h<=16384&&mw>0&&mh>0&&mh<=h/2&&mw<=w&&
                    Integer.parseInt(f[5])+mw<=w+w/64&&Integer.parseInt(f[6])+mh<=h+h/64;
        }
        private synchronized void watch(Object payload,boolean inbound){
            if(!(payload instanceof net.montoyo.wd.gal.GalPacket p))return;
            if(p.op()==net.montoyo.wd.gal.GalPacket.Op.KEY||p.op()==net.montoyo.wd.gal.GalPacket.Op.APPLY)
                log("input "+p.op()+" "+p.value()+" "+p.text());
            counts.merge((inbound?"rx-":"tx-")+p.op(),1,Integer::sum);
            if(p.op()==net.montoyo.wd.gal.GalPacket.Op.STATE){
                maxState=Math.max(maxState,p.data().length);
                int at=p.text().indexOf(':');
                String probe=at<0?p.text():p.text().substring(0,at);
                if(inbound||!probe.matches("[0-9]{1,10}")||p.data().length==0||p.data().length>8192)unexpected=true;
                if(at>=0&&(!layoutServer||!frame(p.text().substring(at+1),true)))unexpected=true;
            }else{
                switch(p.op()){
                    case READY -> {
                        log("READY "+p.value());
                        if(p.value()==2)active=System.nanoTime();
                        if(p.value()==1)layoutPeer=LAYOUT_CAP.equals(p.text());
                    }
                    case DIALOGUE_LAYOUT -> {
                        if(!inbound||!layoutPeer)unexpected=true;
                        if(p.value()==-1){
                            if(!LAYOUT_CAP.equals(p.text())||p.data().length!=0)unexpected=true;
                            else layoutServer=true;
                        }else if(!layoutServer||p.value()<0||p.data().length==0||p.data().length>8192||
                                !frame(p.text().replace(':',','),false)||p.text().indexOf(':')<=0)unexpected=true;
                    }
                    case LOAD_ROOM, HOT_LOAD -> {
                        load=System.nanoTime();bytes=0;tail=0;
                        String n=p.text().replace(':',',');
                        if(!inbound||!frame(n,true)||p.data().length==0||p.data().length>8192||
                                (n.contains(",")&&(!layoutServer||!p.op().name().equals("LOAD_ROOM")||p.text().indexOf(':')<=0)))unexpected=true;
                    }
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
                    case ROOM_FAIL -> {failed++;error=p.text();log("ROOM_FAIL "+error);}
                    case APPLY -> {if(load>0)tail++;log("protocol APPLY "+p.value());}
                    case CAUGHT_UP -> {
                        caught++;long now=System.nanoTime();
                        log("TIMING seq="+p.value()+" activeMs="+(active==0?-1:(now-active)/1000000)+" downloadAndBootMs="+(load==0?-1:(ack-load)/1000000)+
                            " tailMs="+((now-ack)/1000000)+" actions="+tail+" bytes="+bytes);
                        load=0;
                    }
                    case KEY, LEAVE, SYNC, ENTRY, END, START -> log("protocol "+p.op()+" "+p.value());
                    case CAPTURE_ROOM -> {captures++;log("capture");}
                    case ERROR -> {error=p.text(); log("ERROR "+error);}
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
        synchronized void stats(){
            log("PROTOCOL "+counts+" unexpected="+unexpected+" bytes="+transferred+" saved="+saved+" failed="+failed);
        }
    }
    private Protocol protocol=new Protocol();
    private int joins,attempts;
    private boolean reconnecting;
    private long connectStarted;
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
    private int stage,ticks,messages,command,instance,frames;
    private String last="";
    private boolean wasClosed;
    void inspect(){
        browser.executeJavaScript("""
            (()=>{try{
              let fs=window.VLFS, m=window.Module;
              let s=(typeof FS==='object'&&FS.analyzePath('/savedata').exists)?FS.readdir('/savedata').length:-1;
              let v=[typeof WebAssembly.promising, crossOriginIsolated,typeof WDStory,typeof FS,s,m?._saveSpaceId?.startsWith('wdkrkr-room-'),fs?._entries?.get('/wd-story.txt')?.size,fs?._entries?.get('/data.xp3')?.size,
                 fs?._entries?.has('/wd-original.tjs'),document.body.innerText.slice(-290)];
              document.title='wdtest/'+v.join('/')+'/'+Date.now();
            }catch(e){document.title='wdtest/error/'+e.message;}})()
            """,browser.getURL(),0);
    }
    private int seedCount;
    private void saveCheck(boolean seed){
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

    private int burst,interval,delay,px,py,followX,followY,followTicks;
    private boolean laser;
    private String invitation="";
    private void aim(Minecraft mc,ScreenBlockEntity panel,int x,int y){
        var pos=panel.getBlockPos();
        var point=new net.minecraft.world.phys.Vec3(pos.getX()+.125+3.75*(x+.5)/640,
                pos.getY()+2.875-2.75*(y+.5)/360,pos.getZ()+1);
        mc.player.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES,point);
        mc.player.xRotO=mc.player.getXRot();mc.player.yRotO=mc.player.getYRot();
        mc.hitResult=net.montoyo.wd.client.ClientProxy.raycast(64);
    }
    void use(Minecraft mc,ScreenBlockEntity panel,int x,int y,boolean pen){
        mc.player.getInventory().selected=pen?1:0;
        mc.getConnection().send(new net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket(pen?1:0));
        aim(mc,panel,x,y);
        var hit=(net.minecraft.world.phys.BlockHitResult)mc.hitResult;
        var pixel=panel.pointerPixel(FACE,hit.getLocation());
        boolean focus=mc.isWindowActive();
        try{
            if(pen){
                // Background test windows have no OS focus. Exercise the same
                // capture/trace/release entry as a focused player's two edges.
                if(!focus)mc.setWindowActive(true);
                boolean down=net.montoyo.wd.client.LaserPointerInput.handleButton(mc,0,1);
                boolean up=net.montoyo.wd.client.LaserPointerInput.handleButton(mc,0,0);
                log("laser "+x+","+y+" hit="+pixel+" edges="+down+"/"+up);
            }else{
                if(!mc.player.getMainHandItem().isEmpty())throw new AssertionError("hand not empty");
                var result=mc.gameMode.useItemOn(mc.player,net.minecraft.world.InteractionHand.MAIN_HAND,hit);
                log("hand "+x+","+y+" hit="+pixel+" use="+result);
            }
        }finally{if(pen&&!focus)mc.setWindowActive(false);}
    }
    void monitor(Minecraft mc,ScreenBlockEntity panel)throws Exception{
        var field=mc.gui.getChat().getClass().getDeclaredField("allMessages");
        field.setAccessible(true);
        outer:for(var item:(java.util.List<?>)field.get(mc.gui.getChat())){
            var msg=(net.minecraft.client.GuiMessage)item;
            for(var part:msg.content().getSiblings()){
                var event=part.getStyle().getClickEvent();
                if(event==null||!event.getValue().startsWith("/wdvote "))continue;
                String ballot=event.getValue().split(" ")[1];
                if(!ballot.equals(invitation)){
                    invitation=ballot;log("INVITE "+ballot);
                    Files.writeString(DIR.resolve("invite-"+ROLE),ballot);
                }
                break outer;
            }
        }
        if(burst>0&&delay--<=0){
            do{use(mc,panel,px,py,laser);burst--;}while(interval==0&&burst>0);
            delay=interval-1;
        }
        if(followTicks>0&&browser!=null){
            followTicks--;
            if(browser.storyState!=null&&browser.storyState.mode()==StoryState.Mode.WAIT){
                log("immediate next remaining="+followTicks);
                use(mc,panel,followX,followY,laser);followTicks=0;
            }
        }
    }
    void probe(Minecraft mc,ScreenBlockEntity panel)throws Exception{
        var data=panel.getScreen(FACE);
        if(data.browser instanceof WDClientBrowser wd&&wd.gameInput!=null&&wd!=browser){
            // Look at the far corner up close, with the anchor and possibly
            // its section out of view. Both the texture and dot must survive.
            var renderer=mc.getBlockEntityRenderDispatcher().getRenderer(panel);
            check(renderer!=null && renderer.shouldRenderOffScreen(panel),"screen tied to anchor section");
            var bounds=renderer.getRenderBoundingBox(panel);
            var origin=panel.getBlockPos();
            for(double x:new double[]{.125,data.size.x-.125})
                for(double y:new double[]{.125,data.size.y-.125})
                    check(bounds.contains(origin.getX()+x,origin.getY()+y,origin.getZ()+1.0064),
                          "screen corner outside render bounds: "+bounds);
            browser=wd;frames=0;last="";wasClosed=false;
            log("VM "+(++instance));signal("vm-"+PH+"-"+ROLE+"-"+instance);
        }
        if(browser!=null&&browser.hasClosed()&&!wasClosed){wasClosed=true;log("VM closed "+instance);}
        if(browser!=null&&!browser.hasClosed()){
            frames++;
            var s=browser.storyState;
            if(!BACKGROUND&&(frames==130||frames==415||frames==1230)){
                inspect();snap(mc,"engine-"+PH+"-"+instance+"-"+frames);
            }
            if(s!=null&&!s.toString().equals(last)){
                last=s.toString();
                if(s.stable()||frames%80==0)log("state "+s.position()+" "+s.tag()+" choices="+s.choices().size());
            }
        }
        if(TRIO)monitor(mc,panel);
        String f="cmd-"+PH+"-"+ROLE+"-"+(command+1);
        if(!sent(f))return;
        String cmd=read(f); if(cmd.isEmpty())return;
        String[] a=cmd.split(" ");command++;
        log("command "+command+" "+cmd);
        var s=browser==null?null:browser.storyState;
        switch(a[0]){
            case "reconnect" -> {
                // Close the actual client session. A new network connection must not
                // retain a title click, a room slot or a browser from the old one.
                check(TRIO&&!HOST&&BACKGROUND&&stage==7,"background visitor required");
                protocol.stats();
                log("disconnect for new session");
                reconnecting=true;
                mc.level.disconnect();
                mc.disconnect();
                mc.setScreen(new TitleScreen());
                stage=23;ticks=0;
                return;
            }
            case "freshProfile" -> {
                // Only the isolated fixture can rotate its loopback origin. Keep
                // the old IndexedDB intact, like another player joining instead.
                Path run=DIR.toAbsolutePath().getParent().resolve(ROLE).resolve("run");
                check(TRIO&&Files.isSameFile(run,mc.gameDirectory.toPath()),"not the test profile");
                check(browser!=null&&browser.hasClosed(),"stop the room before rotating origin");
                Class<?> web=Class.forName("net.montoyo.wd.gal.GalWeb");
                var views=web.getDeclaredField("views");views.setAccessible(true);
                check(((java.util.Map<?,?>)views.get(null)).isEmpty(),"active Gal view");
                var shutdown=web.getDeclaredMethod("shutdown");shutdown.setAccessible(true);shutdown.invoke(null);
                Files.writeString(run.resolve("config/webdisplay-krkr/.port"),"0");
                log("fresh origin ready");
            }
            case "missOne" -> {
                // Keep the browser edges visible to the protocol, but let one
                // VM miss both SDL events, like an overlay still in transition.
                browser.executeJavaScript("""
                    for(const type of ['mousedown','mouseup']){
                      window.addEventListener(type,e=>e.stopImmediatePropagation(),{capture:true,once:true});
                    }
                    document.title='wdtest/drop-once/'+Date.now();
                    """,browser.getURL(),0);
            }
            case "warm" -> {
                laser=a[1].equals("laser");
                mc.player.getInventory().selected=laser?1:0;
                mc.getConnection().send(new net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket(laser?1:0));
                aim(mc,panel,Integer.parseInt(a[2]),Integer.parseInt(a[3]));
            }
            case "hand","laser","returnHand","returnLaser" -> {
                laser=a[0].toLowerCase(java.util.Locale.ROOT).endsWith("laser");
                px=Integer.parseInt(a[1]);py=Integer.parseInt(a[2]);
                if(a[0].startsWith("return")){
                    use(mc,panel,px,py,laser);followX=Integer.parseInt(a[3]);followY=Integer.parseInt(a[4]);followTicks=80;
                }else{burst=a.length>3?Integer.parseInt(a[3]):1;interval=a.length>4?Integer.parseInt(a[4]):1;delay=0;}
            }
            case "surface" -> {
                int original=org.lwjgl.opengl.GL11.glGetInteger(32873);
                try(var image=new com.mojang.blaze3d.platform.NativeImage(640,360,false)){
                    com.mojang.blaze3d.systems.RenderSystem.bindTexture(browser.getRenderer().getTextureID());
                    image.downloadTexture(0,true);
                    image.writeToFile(DIR.resolve("surface-"+ROLE+"-"+a[1]+".png"));
                }finally{com.mojang.blaze3d.systems.RenderSystem.bindTexture(original);}
            }
            case "clearHand" -> {mc.player.getInventory().selected=0;mc.getConnection().send(new net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket(0));}
            case "snapshot" -> snap(mc,a[1]);
            case "inspect" -> inspect();
            // Exercise the local error listener through the test browser only.
            case "fault" -> browser.executeJavaScript("window.dispatchEvent(new ErrorEvent('error',{error:new WebAssembly.RuntimeError('test fault')}))",browser.getURL(),0);
            case "workerFault","workerNoise" -> {
                check(TRIO&&browser!=null&&!browser.hasClosed(),"no fixture player");
                // Mirror the generated pthread handler that rethrows the event
                // from a real Worker, without touching the game or its threads.
                browser.executeJavaScript("""
                    (()=>{
                      const url=URL.createObjectURL(new Blob(["throw new FAULT_KIND"],{type:'text/javascript'}));
                      const worker=new Worker(url,{name:'em-pthread'});
                      worker.onerror=e=>{
                        console.error('fixture Worker error',e.message,e.error?.name);
                        URL.revokeObjectURL(url);worker.terminate();throw e
                      };
                    })()
                    """.replace("FAULT_KIND",a[0].equals("workerFault")?
                    "WebAssembly.RuntimeError('function signature mismatch')":"TypeError('fixture control')"),browser.getURL(),0);
            }
            case "recover" -> log("recover "+click(mc,"恢复"));
            case "pin" -> log("pin "+click(mc,"固定当前档"));
            case "rejoin" -> log("rejoin "+click(mc,"仅重连我"));
            case "report" -> log("report "+click(mc,"导出诊断"));
            case "history" -> {for(var w:mc.screen.children())if(w instanceof Button b&&b.active&&b.getMessage().getString().startsWith("#"+a[1]+" ")){b.onPress();break;}}
            case "rollback" -> log("rollback "+click(mc,"恢复全房…"));
            case "confirm" -> log("confirm "+click(mc,"再次点击确认恢复"));
            case "space" -> saveCheck(a[1].equals("seed"));
            case "state" -> {
                Files.writeString(DIR.resolve("state-"+PH+"-"+a[1]+"-"+ROLE),String.valueOf(s));
                log("sample "+String.valueOf(s)+" closed="+(browser==null||browser.hasClosed()));protocol.stats();
            }
            case "move" -> browser.sendMouseMove(Integer.parseInt(a[1]),Integer.parseInt(a[2]));
            case "tap" -> tap(Integer.parseInt(a[1]),Integer.parseInt(a[2]));
            case "ctrl" -> browser.sendKeyPress(341,0,2);
            case "release" -> browser.sendKeyRelease(341,0,0);
            case "enter" -> {browser.sendKeyPress(257,0,0);browser.sendKeyRelease(257,0,0);}
            case "vote" -> log("vote "+vote(mc,Integer.parseInt(a[1])));
            case "keys" -> browser.executeJavaScript("""
                for(const t of ['keyup','keydown','keypress'])window.addEventListener(t,e=>{
                    document.title='wdtest/'+e.type+'/'+e.code+'/'+e.keyCode+'/'+Date.now();
                },true);
                """,browser.getURL(),0);
            case "key" -> {
                // Exercise the KeyboardHandler mixin in this test window without OS input.
                var method=net.minecraft.client.KeyboardHandler.class.getDeclaredMethod("keyPress",
                    long.class,int.class,int.class,int.class,int.class);
                method.setAccessible(true);
                int code=Integer.parseInt(a[1]),scan=org.lwjgl.glfw.GLFW.glfwGetKeyScancode(code);
                long window=mc.getWindow().getWindow();
                int mods=a.length>3?Integer.parseInt(a[3]):0;
                if(a.length==2||!a[2].equals("up")){
                    method.invoke(mc.keyboardHandler,window,code,scan,1,mods);
                    if(code==32){
                        var typed=net.minecraft.client.KeyboardHandler.class.getDeclaredMethod("charTyped",long.class,int.class,int.class);
                        typed.setAccessible(true);
                        typed.invoke(mc.keyboardHandler,window,code,mods);
                    }
                }
                if(a.length==2||a[2].equals("up"))method.invoke(mc.keyboardHandler,window,code,scan,0,mods);
                log("input focus="+mc.isWindowActive()+" remote="+net.montoyo.wd.gal.RemoteInput.active());
            }
            case "grab" -> {
                mc.setWindowActive(true);
                for(int action:new int[]{1,0})
                    net.neoforged.neoforge.common.NeoForge.EVENT_BUS.post(
                        new net.neoforged.neoforge.client.event.InputEvent.MouseButton.Pre(1,action,0));
                log("grab focused="+mc.isWindowActive()+" active="+net.montoyo.wd.gal.RemoteInput.active());
            }
            case "remote" -> {
                var hand=net.minecraft.world.InteractionHand.MAIN_HAND;
                var item=mc.player.getItemInHand(hand);
                boolean has=item.is(net.montoyo.wd.registry.ItemRegistry.GAL_REMOTE.get());
                if(has && mc.screen==null)mc.gameMode.useItem(mc.player,hand);
                log("remote held="+has+" focused="+mc.isWindowActive()+" active="+net.montoyo.wd.gal.RemoteInput.active());
            }
            case "remoteStatus" -> log("focus "+mc.isWindowActive()+" remote "+net.montoyo.wd.gal.RemoteInput.active()+
                        " inHand="+mc.player.getMainHandItem().is(net.montoyo.wd.registry.ItemRegistry.GAL_REMOTE.get()));
            case "jump" -> {
                if(net.montoyo.wd.gal.RemoteInput.active()||"up".equals(a[1]))mc.options.keyJump.setDown("down".equals(a[1]));
                log("remote jump "+a[1]+" "+net.montoyo.wd.gal.RemoteInput.active());
            }
            case "menu" -> mc.setScreen(new GalMenu(null,panel,FACE));
            case "next" -> {if(mc.screen!=null)log("next "+click(mc,"下一选项"));}
            case "scene" -> {if(mc.screen!=null)log("scene "+click(mc,"下一场景"));}
            case "fast" -> {if(mc.screen!=null)log("fast "+click(mc,"快进 / 停止"));}
            case "buttons" -> {if(mc.screen!=null)for(var w:mc.screen.children())if(w instanceof Button b) log("button "+b.getMessage().getString()+" "+b.active);}
            case "stop" -> {if(mc.screen!=null)log("stop "+click(mc,"停止游戏"));mc.setScreen(null);}
            case "continue" -> log("resume "+click(mc,"继续"));
            case "start" -> log("start "+(click(mc,"启动")||click(mc,"新开局")));
            case "back" -> mc.setScreen(null);
            case "watch" -> {protocol.stats();stage=22;ticks=0;}
            default -> log("unknown command");
        }
    }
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
    private static final boolean BACKGROUND=Peer.class.getResource("/wdtest.background.json")!=null;
    private int backgroundTicks;
    private void verifyWindow(Minecraft mc){
        long window=mc.getWindow().getWindow();
        if(glfwGetWindowAttrib(window,GLFW_VISIBLE)==GLFW_TRUE)glfwHideWindow(window);
        boolean hidden=glfwGetWindowAttrib(window,GLFW_VISIBLE)==GLFW_FALSE;
        boolean focus=glfwGetWindowAttrib(window,GLFW_FOCUSED)==GLFW_TRUE;
        int cursor=glfwGetInputMode(window,GLFW_CURSOR);
        if(backgroundTicks++%400==0)log("background hidden="+hidden+" focused="+focus+" cursor="+cursor);
        check(hidden&&!focus&&(cursor==GLFW_CURSOR_NORMAL||cursor==GLFW_CURSOR_HIDDEN),"unexpected pointer capture or visible window");
    }
    void tick(ClientTickEvent.Post event){
        if(done)return;
        Minecraft mc=Minecraft.getInstance();
        try{
            check((System.nanoTime()-boot)<TIMEOUT_NANOS&&!sent("abort-"+PH),"timeout or abort");
            if(BACKGROUND)verifyWindow(mc);

            if(ticks++%600==599)log("waiting stage="+stage+" screen="+mc.screen+" state="+(browser==null?null:browser.storyState));
            if(stage==0){
                if(!(mc.screen instanceof TitleScreen)||!MCEF.isInitialized()||mc.getOverlay()!=null)return;
                if(TRIO&&"guest".equals(ROLE)&&sent("late-guest")&&!sent("release-guest")&&!sent("finish-"+PH))return;
                String portKey=TRIO&&sent("port-"+ROLE)?"port-"+ROLE:"port";
                int port=Integer.parseInt(read(portKey));
                check(port>0&&port<=65535,"invalid local port");
                connectStarted=System.currentTimeMillis();
                log("connect start attempt="+(++attempts)+" local="+portKey);
                var entry=new ServerData("local","127.0.0.1:"+port,ServerData.Type.LAN);
                ConnectScreen.startConnecting(mc.screen,mc,new ServerAddress("127.0.0.1",port),entry,false,null);
                stage++;ticks=0;return;
            }
            if(stage>0&&stage!=21&&stage!=22&&sent("finish-"+PH)){
                protocol.stats();stage=21;ticks=0;
                if(mc.level!=null){mc.level.disconnect();mc.disconnect();}
                mc.setScreen(new TitleScreen());
                return;
            }
            if(stage==23){
                if(ticks>=320)throw new IllegalStateException("test session did not close");
                if(ticks<65||mc.level!=null||browser!=null&&!browser.hasClosed())return;
                if(browser!=null&&!wasClosed)log("VM closed "+instance);
                browser=null;wasClosed=false;last="";invitation="";
                burst=followTicks=0;
                protocol=new Protocol();
                stage=0;ticks=0;
                return;
            }
            if(stage==1&&mc.level==null&&mc.screen instanceof net.minecraft.client.gui.screens.DisconnectedScreen){
                log("join interrupted before level afterMs="+(System.currentTimeMillis()-connectStarted));
                if(!TRIO||!sent("retry-join-"+ROLE)||sent("retried-"+ROLE))
                    throw new IllegalStateException("connection closed before entering test world");
                signal("retried-"+ROLE);
                mc.setScreen(new TitleScreen());
                stage=23;ticks=0;
                return;
            }
            if(stage==22){
                if(mc.level!=null||browser!=null&&!browser.hasClosed())return;
                log("server disconnected active peer, browser closed");
                mc.setScreen(new TitleScreen());
                stage=21;ticks=0;return;
            }
            if(stage==21){
                if(ticks<70 || browser!=null&&!browser.hasClosed()&&ticks<240)return;
                log("disconnected, browser closed before title quit");
                finish(mc,true);return;
            }
            if(mc.player==null||mc.level==null||mc.getConnection()==null)return;
            if(stage==1){
                check(mc.getSingleplayerServer()==null,"unexpected integrated server");
                mc.getConnection().getConnection().channel().pipeline().addBefore("packet_handler","wd_test_gal",protocol);
                log("joined "+mc.player.getName().getString()+" pid="+ProcessHandle.current().pid());
                log("join completed attempt="+attempts+" joined="+(++joins)+" connectMs="+(System.currentTimeMillis()-connectStarted));
                if(joins==1)MCEF.getClient().addDisplayHandler(new org.cef.handler.CefDisplayHandlerAdapter(){
                    @Override public void onTitleChange(org.cef.browser.CefBrowser b,String title){
                        if(title.startsWith("wdtest/")||title.startsWith("space/"))log(title);
                    }
                    @Override public boolean onConsoleMessage(org.cef.browser.CefBrowser b, org.cef.CefSettings.LogSeverity level,
                        String message,String src,int line){
                        if(message!=null&&message.matches("(?is).*(error|abort|fail|exception|invalid|xp3|tjs|unsupp|loaded|warn|panic|memory|cannot|not found|missing|fatal).*")
                            &&messages++<200) log("CEF "+level+" "+message.substring(0,Math.min(message.length(),360)));
                        return false;
                    }
                });
                if(reconnecting){reconnecting=false;signal("reconnected-"+ROLE+"-"+joins);}
                stage++;ticks=0;return;
            }
            if(!sent("wall-"+PH)||(!HOST&&!sent((TRIO?ROLE:"guest")+"-"+PH)))return;
            if(browser!=null&&browser.hasClosed()&&!wasClosed){wasClosed=true;log("VM closed "+instance);}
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
                    if(!HOST){signal(TRIO?"at-screen-"+ROLE:"at-screen-"+PH);stage=7;ticks=0;return;}
                    if(TRIO&&(!sent("at-screen-third")||(!sent("at-screen-guest")&&!sent("late-guest"))))return;
                    mc.setScreen(new GalMenu(null,panel,FACE));
                    if(RESUME||sent("installed-host")){stage=6;ticks=0;return;}
                }
                case 3 -> {if(!click(mc,"本机上传"))return;}
                case 4 -> {if(!click(mc,"上传"))return;}
                case 5 -> {
                    if(!protocol.complete||!click(mc,"服务器游戏"))return;
                    signal("uploaded");
                }
                case 6 -> {
                    if(ticks<30)return;
                    if(!(RESUME?click(mc,"继续"):click(mc,"启动")||TRIO&&click(mc,"新开局"))){
                        if(RESUME&&ticks>=230){
                            log("resume missing: leaving menu open");stage=7;ticks=0;
                        }
                        return;
                    }
                    log("click start");
                }
                case 7 -> {probe(mc,panel);return;}
                default -> throw new IllegalStateException();
            }
            stage++;ticks=0;
            log("stage "+stage);
        }catch(Throwable t){t.printStackTrace();finish(mc,false);}
    }
}
