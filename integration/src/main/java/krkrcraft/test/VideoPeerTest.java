package krkrcraft.test;

import com.cinemamod.mcef.MCEF;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.*;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.montoyo.wd.WebDisplays;
import net.montoyo.wd.block.ScreenBlock;
import net.montoyo.wd.client.gui.GuiScreenConfig;
import net.montoyo.wd.client.gui.controls.Button;
import net.montoyo.wd.client.gui.controls.CheckBox;
import net.montoyo.wd.config.CommonConfig;
import net.montoyo.wd.entity.*;
import net.montoyo.wd.registry.BlockRegistry;
import net.montoyo.wd.utilities.VideoType;
import net.montoyo.wd.utilities.browser.WDClientBrowser;
import net.montoyo.wd.utilities.data.BlockSide;
import net.montoyo.wd.utilities.math.*;
import net.montoyo.wd.utilities.serialization.NameUUIDPair;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.common.NeoForge;
import org.cef.callback.CefCallback;
import org.cef.handler.CefResourceHandlerAdapter;
import org.cef.misc.IntRef;
import org.cef.misc.StringRef;
import org.cef.network.CefRequest;
import org.cef.network.CefResponse;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.concurrent.CompletableFuture;

final class VideoPeerTest {
    private static final boolean HOST = "host".equals(System.getProperty("wdtest.peer"));
    private static final Path SIGNAL = Path.of(System.getProperty("wdtest.signals"));
    private static final String WORLD="WD-Sync-"+System.getProperty("wdtest.round","1");
    private static final boolean YOUTUBE=Boolean.getBoolean("wdtest.youtube");
    private static final String BILI="https://www.bilibili.com/video/BV1TESTONLY9/?p=2";
    private static final String LINK=YOUTUBE ? "https://www.youtube.com/watch?v=wd-sim-test" : BILI;
    private static final BlockSide FACE=BlockSide.SOUTH;
    private final long start = System.nanoTime();
    private int stage,ticks;
    private final GalPeer gal=Boolean.getBoolean("wdtest.gal")?new GalPeer():null;
    private BlockPos wall;
    private ScreenBlockEntity screen;
    private ScreenData data;
    private CompletableFuture<Void> task;
    private volatile String observed="",laserObserved="";
    private volatile int responses;
    private static void log(String text){System.out.println("WD_TEST "+text);}
    private static void check(boolean value,String message){if(!value)throw new AssertionError(message);}
    private static boolean sent(String name){return Files.exists(SIGNAL.resolve(name));}
    private static void signal(String name,String value)throws IOException {
        var tmp=SIGNAL.resolve(name+".pending");
        Files.writeString(tmp,value);
        Files.move(tmp,SIGNAL.resolve(name),StandardCopyOption.ATOMIC_MOVE);
    }
    private void next(int n){stage=n;ticks=0;log("stage "+stage);}
    VideoPeerTest(){ NeoForge.EVENT_BUS.addListener(this::tick); }

    private void fixture() throws Exception {
        var stream=getClass().getResourceAsStream("/wd-silent.html");
        check(stream!=null,"missing silent fixture");
        byte[] html;
        try (stream) {html=new String(stream.readAllBytes(),StandardCharsets.UTF_8)
                .replace("__START__",HOST?"13":"2").getBytes(StandardCharsets.UTF_8);}
        // This isolated test client serves the entire page locally, no Bilibili content is fetched.
        boolean registered=MCEF.getApp().getHandle().registerSchemeHandlerFactory("https",YOUTUBE ? "www.youtube.com" : "www.bilibili.com",
            (browser,frame,scheme,req)->new CefResourceHandlerAdapter() {
                private int offset;
                public boolean processRequest(CefRequest request, CefCallback callback) {
                    responses++;
                    callback.Continue();
                    return true;
                }
                public void getResponseHeaders(CefResponse response, IntRef length, StringRef redirect) {
                    response.setStatus(200);
                    response.setMimeType("text/html");
                    length.set(html.length);
                }
                public boolean readResponse(byte[] out,int count, IntRef written,CefCallback callback) {
                    int n=Math.min(count,html.length-offset);
                    System.arraycopy(html,offset,out,0,n);
                    offset+=n;
                    written.set(n);
                    return n!=0;
                }
            });
        check(registered,"failed to install local site fixture");
        MCEF.getClient().addDisplayHandler(new org.cef.handler.CefDisplayHandlerAdapter(){
            @Override public void onTitleChange(org.cef.browser.CefBrowser b,String title) {
                if (title.startsWith("wdlaser/")) laserObserved=title;
                if (title.startsWith("wdmedia/") || title.startsWith("error/")) observed=title;
            }
        });
    }

    private void verifyURLs(){
        String key=VideoType.identify(BILI).key();
        check(key.equals("bili:BV1TESTONLY9:p2"),"unexpected Bilibili key "+key);
        check(key.equals(VideoType.identify("https://player.bilibili.com/player.html?bvid=BV1TESTONLY9&p=2&t=3").key()),"player link");
        check(!key.equals(VideoType.identify(BILI.replace("p=2","p=1")).key()),"different pages");
        check(VideoType.identify("https://player.bilibili.com/player.html?aid=123&cid=55&p=8").key().equals("bili:av123:cid55"),"cid precedence");
        check(VideoType.identify("https://www.bilibili.com/bangumi/play/ep123").key().equals("bili:ep123"),"episode");
        check(VideoType.identify("https://live.bilibili.com/123")==null,"live stream");
        check(VideoType.identify("https://www.youtube.com/watch?v=test").key().equals(VideoType.identify("https://youtu.be/test").key()),"YouTube alias");
        check(VideoType.identify("https://www.youtube.com/embed/test").key().equals("yt:test"),"YouTube embed");
        check(VideoType.samePlatform("https://www.bilibili.com/",key) &&
              !VideoType.samePlatform("https://www.youtube.com/",key),"resolved platform");
        log("OK Bilibili video, p, CID, episode and YouTube URLs");
    }

    private void publish(MinecraftServer server) {
        try {
            var level=server.overworld();
            var player=server.getPlayerList().getPlayers().getFirst();
            wall=player.blockPosition().offset(-2,0,-4);
            var block=BlockRegistry.SCREEN_BLOCk.get();
            for(int x=0;x<4;x++)for(int y=0;y<3;y++)
                level.setBlock(wall.offset(x,y,0),block.defaultBlockState().setValue(ScreenBlock.hasTE,x==0 && y==0),3);
            var panel=(ScreenBlockEntity)level.getBlockEntity(wall);
            panel.addScreen(FACE,new Vector2i(4,3),new Vector2i(640,360),player,true);
            if (Boolean.getBoolean("wdtest.sable")) wall=KeyboardTest.newScenario().publish(level,wall);
            // Local development world only, no LAN broadcast or public listener.
            var local=InetAddress.getByName("127.0.0.1");
            int port;
            try(var socket=new ServerSocket(0,1,local)){port=socket.getLocalPort();}
            server.setUsesAuthentication(false);
            server.getConnection().startTcpServerListener(local,port);
            signal("wall",Long.toString(wall.asLong()));
            signal("port",Integer.toString(port));
        } catch(Exception e){throw new RuntimeException(e);}
    }
    private void configure(Minecraft mc,boolean enable,boolean force){
        var gui=new GuiScreenConfig(net.minecraft.network.chat.Component.literal("test"),screen,FACE,
                new NameUUIDPair[0],51,51);
        mc.setScreen(gui);
        if(force) {
            Button btn=gui.getControlByName("btnSyncVideo");
            check(btn!=null && !btn.isDisabled(),"sync now disabled");
            gui.onClick(new Button.ClickEvent(btn));
        } else {
            CheckBox cb=gui.getControlByName("cbSyncEnabled");
            check(cb!=null && !cb.isDisabled(),"sync disabled");
            cb.setChecked(enable);
            gui.onCheckboxChanged(new CheckBox.CheckedEvent(cb));
        }
        mc.setScreen(null);
    }
    private void js(String code){((org.cef.browser.CefBrowser)data.browser).executeJavaScript(code,"test",0);}
    private double time(){return Double.parseDouble(observed.split("/")[1]);}
    private boolean paused(){return Boolean.parseBoolean(observed.split("/")[2]);}
    private float speed(){return Float.parseFloat(observed.split("/")[3]);}
    private void finish(Minecraft mc,boolean ok) {
        stage=-1;
        log(ok?"PASS":"FAIL");
        try {Files.writeString(Path.of("wdtest.result"),ok?"PASS":"FAIL");}
        catch(Exception e){throw new IllegalStateException(e);}
        mc.stop();
    }
    private static final String FIRST="https://www.bilibili.com/video/BV1CLICK0001/?p=3&from=home";
    private static final String SECOND="https://www.bilibili.com/video/BV1CLICK0002/?p=4";
    private WDClientBrowser original;
    private BlockPos large;
    private void linkFixture(boolean script){
        String control=script
            ? "<button onclick=\"window.open('/video/BV1CLICK0002/?p=4','_blank')\">open</button>"
            : "<a target='_blank' href='//www.bilibili.com/video/BV1CLICK0001/?p=3&amp;from=home'><span>card</span></a>";
        js("document.body.innerHTML=`<style>a,span,button{position:fixed;inset:0;width:100%;height:100%;z-index:1000}</style>"+control+"`;"
            +"document.title='wdlaser/link"+(script?2:1)+"'");
    }
    private void moveViewer(Minecraft mc,BlockPos anchor,int width,int height,double distance) {
        var server=mc.getSingleplayerServer();
        double y=anchor.getY();
        task=CompletableFuture.runAsync(()->{
            var p=server.getPlayerList().getPlayers().getFirst();
            p.teleportTo(anchor.getX()+width*0.5,y,anchor.getZ()+1+distance);
        },server);
    }
    private void testLinks(Minecraft mc){
        try {
            if(stage==30&&laserObserved.equals("wdlaser/link1")&&ticks>5){
                if(!HOST){signal("empty-ready","ok");next(31);}
                else if(sent("empty-ready")){MaintenanceTest.linkClick(mc,wall,data,false);next(31);}
            }else if(stage==31&&FIRST.equals(data.url)&&FIRST.equals(original.getURL())&&ticks>10){
                check(original==data.browser && !original.isReleased(),"empty hand replaced the view");
                check(data.syncMedia.endsWith(":p3"),"first page URL "+data.syncMedia);
                log("OK empty hand -> nested target blank card "+data.url);
                linkFixture(true);next(32);
            }else if(stage==32&&laserObserved.equals("wdlaser/link2")&&ticks>5){
                if(!HOST){signal("popup-ready","ok");next(33);}
                else if(sent("popup-ready")){MaintenanceTest.linkClick(mc,wall,data,true);next(33);}
            }else if(stage==33&&SECOND.equals(data.url)&&SECOND.equals(original.getURL())&&ticks>10){
                check(original==data.browser&&!original.isReleased()&&WDClientBrowser.openViewCount()==1,"extra browser");
                check(data.syncMedia.endsWith(":p4"),"second page URL "+data.syncMedia);
                log("OK laser -> window.open same view "+data.url);
                js("window.open('https://www.bilibili.com/video/BV1BLOCK0001/','_blank')");
                next(34);
            }else if(stage==34&&ticks>15){
                check(SECOND.equals(original.getURL()),"unsolicited popup navigated");
                if(!HOST){signal("done","ok");next(15);return;}
                moveViewer(mc,wall,4,3,49);next(35);
            }else if(stage==35&&ticks>20&&task.isDone()){
                task.join();
                check(screen.isLoaded()&&original==data.browser,"4x3 should remain open at 49");
                moveViewer(mc,wall,4,3,51);next(36);
            }else if(stage==36&&ticks>20&&task.isDone()){
                task.join();
                check(!screen.isLoaded()&&data.browser==null&&original.hasClosed(),"4x3 not closed at 51");
                moveViewer(mc,wall,4,3,49);next(37);
            }else if(stage==37&&ticks>20&&task.isDone()){
                task.join();
                check(!screen.isLoaded()&&data.browser==null,"4x3 reloaded in gap");
                moveViewer(mc,wall,4,3,47);next(38);
            }else if(stage==38&&ticks>20&&task.isDone()){
                task.join();
                check(screen.isLoaded()&&data.browser!=null,"4x3 not active at 47");
                log("OK 4x3 enters at 47, holds at 49, closes at 51, no reopening at 49");
                large=wall.offset(12,0,0);
                var server=mc.getSingleplayerServer();
                task=CompletableFuture.runAsync(()->{
                    var level=server.overworld();
                    for(int x=0;x<16;x++)for(int y=0;y<9;y++)
                        level.setBlock(large.offset(x,y,0),BlockRegistry.SCREEN_BLOCk.get().defaultBlockState()
                            .setValue(ScreenBlock.hasTE,x==0&&y==0),3);
                    var panel=(ScreenBlockEntity)level.getBlockEntity(large);
                    panel.addScreen(FACE,new Vector2i(16,9),new Vector2i(640,360),server.getPlayerList().getPlayers().getFirst(),true);
                },server);
                next(39);
            }else if(stage==39&&ticks>15&&task.isDone()){
                task.join();
                moveViewer(mc,large,16,9,76);next(40);
            }else if(stage==40&&ticks>25&&task.isDone()){
                task.join();
                var panel=(ScreenBlockEntity)mc.level.getBlockEntity(large);
                check(panel!=null && panel.getScreen(FACE)!=null,"large anchor unavailable at 76, check view distance");
                check(!panel.isLoaded()&&panel.getScreen(FACE).browser==null,"large still open at 76");
                moveViewer(mc,large,16,9,71);next(41);
            }else if(stage==41&&ticks>25&&task.isDone()){
                task.join();
                var panel=(ScreenBlockEntity)mc.level.getBlockEntity(large);
                check(panel!=null&&panel.isLoaded()&&panel.getScreen(FACE).browser!=null,"large not active at 71");
                var renderer=mc.getBlockEntityRenderDispatcher().getRenderer(panel);
                check(renderer!=null&&renderer.shouldRender(panel,mc.player.getEyePosition()),"large renderer culled at 71");
                var server=mc.getSingleplayerServer();
                task=CompletableFuture.runAsync(()->{
                    try{((ScreenBlockEntity)server.overworld().getBlockEntity(large)).setScreenURL(FACE,FIRST);}
                    catch(IOException e){throw new java.io.UncheckedIOException(e);}
                },server);
                next(42);
            }else if(stage==42&&ticks>15&&task.isDone()){
                task.join();
                var panel=(ScreenBlockEntity)mc.level.getBlockEntity(large);
                check(FIRST.equals(panel.getScreen(FACE).url),"missing distant URL update");
                log("OK 16x9 closed at 76, loaded, rendered and received server update at 71");
                next(21);
            }
        }catch(Exception ex){throw new RuntimeException(ex);}
    }
    private void tick(ClientTickEvent.Post event){
        if(stage<0)return;
        var mc=Minecraft.getInstance();
        ticks++;
        try {
            if (ticks%100==0) log("waiting "+stage+" "+observed+" "+laserObserved+" served="+responses+
                    (data==null?"":" enabled="+data.syncEnabled+" master="+data.syncMasterUUID+" key="+data.syncMedia+" seq="+data.pendingProbe));
            if ((System.nanoTime()-start)/1_000_000_000L>(gal==null?155:305) || sent(HOST?"guest.failed":"host.failed"))
                throw new AssertionError("timeout or peer failure "+stage+" "+observed+" "+mc.screen);
            if (observed.startsWith("error/")) throw new AssertionError(observed);
            if(stage>=30&&stage<50){testLinks(mc);return;}
            if(stage==300){if(gal.step(mc,screen))next(15);return;}
            if (stage==0 && mc.screen instanceof TitleScreen && MCEF.isInitialized() && mc.getOverlay()==null) {
                check(Files.isRegularFile(Path.of("wdtest.result")) && Files.isDirectory(SIGNAL),"test directory");
                verifyURLs();
                if(gal==null)fixture();
                CommonConfig.Browser.homepage=gal==null?LINK:"about:blank";
                WebDisplays.INSTANCE.miniservPort=0;
                if(HOST) {
                    // Keep the anchor chunk loaded for the >64 block checks.
                    if(gal==null&&!YOUTUBE&&!Boolean.getBoolean("wdtest.sable"))mc.options.renderDistance().set(8);
                    next(1);
                    var settings=new LevelSettings(WORLD,GameType.CREATIVE,false,Difficulty.PEACEFUL,true,
                            new GameRules(),WorldDataConfiguration.DEFAULT);
                    mc.createWorldOpenFlows().createFreshLevel(WORLD,settings,new WorldOptions(100L,false,false),
                            access->access.registryOrThrow(Registries.WORLD_PRESET).getHolderOrThrow(WorldPresets.FLAT)
                                    .value().createWorldDimensions(),mc.screen);
                } else next(2);
            } else if(stage==1 && mc.player!=null && mc.screen==null && ++ticks>30) {
                var server=mc.getSingleplayerServer();
                task=CompletableFuture.runAsync(()->publish(server),server);
                next(3);
            } else if(stage==2 && sent("port") && sent("ready")) {
                int port=Integer.parseInt(Files.readString(SIGNAL.resolve("port")));
                wall=BlockPos.of(Long.parseLong(Files.readString(SIGNAL.resolve("wall"))));
                var entry=new ServerData("local","127.0.0.1:"+port,ServerData.Type.LAN);
                next(3);
                ConnectScreen.startConnecting(mc.screen,mc,new ServerAddress("127.0.0.1",port),entry,false,null);
            } else if(stage==3 && (task==null || task.isDone()) && mc.player!=null && mc.level!=null && mc.screen==null) {
                if(task!=null)task.join();
                if(!(mc.level.getBlockEntity(wall) instanceof ScreenBlockEntity tile))return;
                screen=tile;
                if(gal!=null){next(300);return;}
                data=tile.getScreen(FACE);
                if(data==null)return;
                if(data.browser==null)data.createBrowser(tile,false);
                if(data.browser==null)return;
                next(4);
            } else if(stage==4 && observed.startsWith("wdmedia/") && responses>0 && ticks>10) {
                check(data.url.equals(LINK),"lost video URL "+data.url);
                log("OK "+(YOUTUBE?"YouTube adapter":"Bilibili adapter")+" local VP8 via CEF "+observed);
                if(HOST){
                    configure(mc,true,false);
                    next(5);
                } else {
                    check(data.userSyncEnabled,"late join failed to receive settings");
                    next(6);
                }
            } else if(stage==5 && data.syncMasterUUID!=null) {
                check(data.syncMasterUUID.equals(mc.player.getUUID()) && Math.abs(data.syncPlaybackTime-13)<0.3,"initial position");
                var saved=ScreenData.deserialize(data.serialize(mc.level.registryAccess()),mc.level.registryAccess());
                check(saved.userSyncEnabled && saved.syncEnabled && saved.syncMasterUUID==null,"sync persistence");
                log("OK GUI enabled server session and flag round trip");
                signal("ready","ok");
                next(7);
            } else if(stage==6 && Math.abs(time()-13)<0.3 && paused()){
                check(data.syncMasterUUID!=null && !mc.player.getUUID().equals(data.syncMasterUUID),"wrong guest host");
                log("OK late join paused at "+time());
                var wrong=new net.montoyo.wd.controls.builtin.ForceSyncBroadcast(
                        YOUTUBE?"yt:other":"bili:BV1TESTONLY9:p1",52,true,1,java.util.UUID.randomUUID());
                wrong.handleClient(wall,FACE,screen,null);
                check(Math.abs(data.syncPlaybackTime-13)<0.3,"crossed into different part");
                log("OK ignored different video or part");
                signal("joined","ok");next(8);
            } else if(stage==7 && sent("joined")){
                js("media.currentTime=21;media.playbackRate=1.5;media.play()");
                next(9);
            } else if(stage==8 && time()>21 && !paused() && Math.abs(speed()-1.5)<0.01){
                log("OK seek, play and 1.5x "+observed);
                signal("playing","ok");next(10);
            } else if(stage==9 && sent("playing")){
                js("media.pause();media.currentTime=32"); next(11);
            } else if(stage==10 && paused() && Math.abs(time()-32)<0.3){
                log("OK host pause at "+time());
                js("media.currentTime=45;media.playbackRate=1");
                next(12);
            } else if(stage==12 && time()>44 && ticks>=2){
                configure(mc,true,true);next(13);
            } else if(stage==11 && paused() && Math.abs(time()-45)<0.3 && speed()==1 && !mc.player.getUUID().equals(data.syncMasterUUID)){
                log("OK forced host change at "+time());
                configure(mc,false,false);next(14);
            } else if(stage==13 && !data.userSyncEnabled && data.syncMasterUUID==null) {
                log("OK remote setting disabled");
                MaintenanceTest.prepareLaser(data);
                next(17);
            } else if(stage==17 && laserObserved.equals("wdlaser/ready")) {
                signal("laser-ready","ok");
                next(18);
            } else if(stage==14 && sent("laser-ready") && !data.userSyncEnabled) {
                MaintenanceTest.prepareLaser(data);
                next(19);
            } else if(stage==19 && laserObserved.equals("wdlaser/ready")) {
                MaintenanceTest.laser(mc,wall,data);
                next(18);
            } else if(stage==18 && laserObserved.equals("wdlaser/d0,u0,d2,u2,d0,u0")){
                next(20);
            } else if(stage==20 && ticks>10) {
                check(laserObserved.equals("wdlaser/d0,u0,d2,u2,d0,u0"),"duplicate event "+laserObserved);
                log("OK "+(HOST?"local":"remote")+" laser DOM sequence "+laserObserved);
                if(!YOUTUBE&&!Boolean.getBoolean("wdtest.sable")){
                    original=(WDClientBrowser)data.browser;
                    linkFixture(false); next(30);
                }else if(HOST)next(21);
                else {signal("done","ok");next(15);}
            } else if(stage==21 && sent("done")) {
                signal("exit","ok");next(15);
            } else if(stage==15 && sent("exit") && (!HOST || ticks>20)) {
                next(16);
                mc.level.disconnect();
                mc.disconnect(new TitleScreen());
                mc.setScreen(new TitleScreen());
            } else if(stage==16 && ticks>12 && WDClientBrowser.openViewCount()==0) {
                log("OK media session released, native open=0");
                finish(mc,true);
            }
        } catch(Throwable ex){
            log("FAIL stage="+stage+" "+ex);
            ex.printStackTrace();
            try {signal(HOST?"host.failed":"guest.failed","failed");} catch(Exception ignored){}
            finish(mc,false);
        }
    }
}
