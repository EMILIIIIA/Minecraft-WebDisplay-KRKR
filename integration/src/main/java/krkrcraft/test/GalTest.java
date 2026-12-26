package krkrcraft.test;

import com.cinemamod.mcef.MCEF;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.Button;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.montoyo.wd.client.gui.GuiScreenConfig;
import net.montoyo.wd.compat.ScreenSpace;
import net.montoyo.wd.entity.ScreenBlockEntity;
import net.montoyo.wd.gal.GalMenu;
import net.montoyo.wd.utilities.data.BlockSide;
import net.montoyo.wd.utilities.browser.WDClientBrowser;

public final class GalTest implements KeyboardTest.Scenario {
    private static final BlockSide FACE=BlockSide.SOUTH;
    private int step,tick;
    private static final boolean CONTROLS=Boolean.getBoolean("wdtest.controls");
    private int started,skipped,stopped;
    private volatile String gain="";
    private static void drag(GuiScreenConfig screen, ScreenBlockEntity panel, int level) {
        try {
            var f=net.montoyo.wd.client.gui.WDScreen.class.getDeclaredField("controls");
            f.setAccessible(true);
            for (Object c : (java.util.List<?>)f.get(screen)) if (c instanceof net.montoyo.wd.client.gui.controls.VolumeSlider s) {
                double x=s.getX()+3+(s.getWidth()-6)*level/100.0,y=s.getY()+8;
                screen.mouseClicked(s.getX()+3,y,0);
                screen.mouseDragged(x,y,0,x-s.getX()-3,0);
                screen.mouseReleased(x,y,0);
                check(net.montoyo.wd.client.audio.ScreenVolume.get(panel,FACE)==level,"slider "+level);
                log("OK slider "+level);
                return;
            }
            throw new AssertionError("missing volume slider");
        } catch (ReflectiveOperationException e) { throw new RuntimeException(e); }
    }
    private void measureGain() {
        browser.executeJavaScript("""
            (async()=>{
                const ctx=new OfflineAudioContext(1,128,48000);
                const source=ctx.createConstantSource();
                source.connect(ctx.destination);
                source.start();
                const audio=await ctx.startRendering();
                document.title='wdgain/'+Math.round(100*audio.getChannelData(0)[32])+'/'+Date.now();
            })();
            """,browser.getURL(),0);
    }
    private volatile String progress="";
    private GuiScreenConfig menu;
    private WDClientBrowser browser;
    private static void log(String message){System.out.println("WD_TEST GAL "+message);}
    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    @Override public BlockPos publish(ServerLevel l,BlockPos p){return p;}
    private static void snap(Minecraft mc,String name){
        Screenshot.grab(mc.gameDirectory,name+".png",mc.getMainRenderTarget(),msg->{});
    }
    private static boolean click(Minecraft mc,String label){
        for(var w:mc.screen.children())if(w instanceof Button b && b.active&&b.getMessage().getString().equals(label)){
            b.onPress();return true;
        }
        return false;
    }
    private static void tap(WDClientBrowser browser,int x,int y){
        browser.sendMouseMove(x,y);browser.sendMousePress(x,y,0);browser.sendMouseRelease(x,y,0);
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
    private String home="about:blank";
    private void use(Minecraft mc,BlockPos pos,boolean shift){
        var player=mc.player;
        var point=net.minecraft.world.phys.Vec3.atCenterOf(pos).add(0,0,0.5);
        player.lookAt(EntityAnchorArgument.Anchor.EYES,point);
        check(player.getMainHandItem().isEmpty(),"expected empty hand");
        mc.getConnection().send(new net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket(player,
              shift ? net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket.Action.PRESS_SHIFT_KEY : net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket.Action.RELEASE_SHIFT_KEY));
        player.setShiftKeyDown(shift);
        var hit=new net.minecraft.world.phys.BlockHitResult(point,net.minecraft.core.Direction.SOUTH,pos,false);
        mc.gameMode.useItemOn(player,net.minecraft.world.InteractionHand.MAIN_HAND,hit);
        if(shift){
            player.setShiftKeyDown(false);
            mc.getConnection().send(new net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket(player,net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket.Action.RELEASE_SHIFT_KEY));
        }
        log("use empty hand shift="+shift);
    }
    @Override public boolean step(Minecraft mc, BlockPos wall,BlockPos keys) {
        if(step==0 && KeyboardTest.ACTIVATE){
            if(++tick==12)use(mc,wall.offset(2,1,0),false);
            if(tick<=12)return false;
            if(tick%20==0)log("waiting for face, state="+mc.level.getBlockState(wall)+" panel="+mc.level.getBlockEntity(wall));
            check(tick<120,"no client face after first right click");
            if(!(mc.level.getBlockEntity(wall) instanceof ScreenBlockEntity instance)||instance.getScreen(FACE)==null)return false;
            log("OK empty-hand activation in "+(tick-12)+" ticks");
            step=-2;tick=0;return false;
        }
        if(step==-2){
            if(++tick==8){
                var srv=mc.getSingleplayerServer();
                srv.execute(()->{
                    var level=srv.overworld();
                    var block=level.getBlockState(wall).getBlock();
                    var player=srv.getPlayerList().getPlayers().getFirst();
                    for(int x=0;x<4;x++){
                        var p=wall.offset(x,2,0);
                        level.setBlockAndUpdate(p,block.defaultBlockState());
                        block.setPlacedBy(level,p,block.defaultBlockState(),player,new net.minecraft.world.item.ItemStack(block));
                    }
                    var original=(ScreenBlockEntity)level.getBlockEntity(wall);
                    log("resized server anchor state="+level.getBlockState(wall)+" faceCount="+(original==null?"absent":original.screenCount()));
                });
            }
            if(tick==36)use(mc,wall.offset(2,1,0),true);

            if(tick==69){
                var obj=(ScreenBlockEntity)mc.level.getBlockEntity(wall);
                log("resized client anchor state="+mc.level.getBlockState(wall)+" faceCount="+(obj==null?"absent":obj.screenCount()));
                check(obj!=null&&obj.getScreen(FACE)!=null&&obj.getScreen(FACE).size.y==3,"no resized client face");
                check(mc.screen instanceof GuiScreenConfig,"Shift activation should open settings");
                mc.setScreen(null);
                // Recreate an older save with four columns of face data on a five-column wall.
                var srv=mc.getSingleplayerServer();
                srv.execute(()->{
                    var level=srv.overworld();
                    var screen=level.getBlockState(wall).getBlock();
                    for(int y=0;y<3;y++)level.setBlockAndUpdate(wall.offset(4,y,0),screen.defaultBlockState());
                });
                obj.disableScreen(FACE); // Simulate a lost client face before another settings request.
                step=-1;tick=0;
            }
            return false;
        }
        if(step==-1){
            if(++tick==24)use(mc,wall.offset(2,1,0),true);
            check(tick<100,"no settings after shift click");
            if(!(mc.screen instanceof GuiScreenConfig config))return false;
            menu=config;log("OK settings via Shift + right click");
            step=1;tick=0;return false;
        }
        var panel=(ScreenBlockEntity)mc.level.getBlockEntity(wall);
        var data=panel.getScreen(FACE);
        if(data==null){check(++tick<160,"missing screen after launch");return false;}
        if(++tick>3650)throw new AssertionError("Gal stage "+step+" "+progress);
        if(step==0){
            mc.player.lookAt(EntityAnchorArgument.Anchor.EYES,ScreenSpace.center(wall,FACE,data));
            menu=new GuiScreenConfig(Component.empty(),panel,FACE,data.friends.toArray(net.montoyo.wd.utilities.serialization.NameUUIDPair[]::new),data.friendRights,data.otherRights);
            mc.setScreen(menu);
        }else if(step==1){
            home=data.url;
            if(KeyboardTest.ACTIVATE){
                check(data.size.x==5 && data.size.y==3,"legacy dimensions not repaired");
                check(data.resolution.x==608 && data.resolution.y==352,"incorrect default resolution");
                check(mc.player.getUUID().equals(data.owner.uuid),"owner lost");
            }
            if(tick<6)return false;
            if(CONTROLS) {
                if(tick==6) {
                    log("stored volume="+net.montoyo.wd.client.audio.ScreenVolume.get(panel,FACE)+" wall="+wall);
                    drag(menu,panel,37);
                }
                if(tick<10)return false;
            }
            snap(mc,"wd-config");
            try{
                var f=GuiScreenConfig.class.getDeclaredField("btnGal");
                f.setAccessible(true);
                var button=(net.montoyo.wd.client.gui.controls.Button)f.get(menu);
                menu.onClick(new net.montoyo.wd.client.gui.controls.Button.ClickEvent(button));
            }catch(Exception ex){throw new RuntimeException(ex);}
            check(mc.screen instanceof GalMenu,"game library menu");
            log("OK settings to Gal menu");
        }else if(step==2){
            if(tick<10)return false;
            if(tick%30==0||tick==10)snap(mc,"wd-library");
            if(!click(mc,"启动"))return false;
            if(KeyboardTest.ACTIVATE)panel.disableScreen(FACE);
            MCEF.getClient().addDisplayHandler(new org.cef.handler.CefDisplayHandlerAdapter(){
                @Override public void onTitleChange(org.cef.browser.CefBrowser view,String title) {
                    if(title.startsWith("wdgain/")){gain=title;log(title);}
                    if(title.startsWith("wdgame/")){progress=title;log(title);}
                }
            });
            log("OK launch selected record");
        }else if(step==3){
            if(!(data.browser instanceof WDClientBrowser wd)||wd.gameInput==null)return false;
            browser=wd;
            log("OK game browser");
        }else if(step==4){
            if(KeyboardTest.ACTIVATE){
                check(data.browser==browser&&browser.gameInput!=null,"game browser replaced");
                if(tick==5)browser.loadURL("about:blank"); // late navigation during initial CEF load
                if(CONTROLS) {
                    var s=browser.storyState;
                    if(s!=null && s.movie() && started==0)started=tick;
                    if(started!=0 && tick==started+12) {
                        skipped=tick;
                        use(mc,wall.offset(2,1,0),false);
                        log("movie click "+s);
                    }
                    if(s!=null && skipped!=0 && s.mode()==net.montoyo.wd.gal.StoryState.Mode.STOP && stopped==0){
                        stopped=tick;
                        log("opening stopped after "+(tick-skipped)+" ticks at "+s.storage()+" "+s.label());
                    }
                    if(tick==185)measureGain();
                    if(tick==230)check(gain.startsWith("wdgain/37/"),"missing initial gain "+gain);
                    if(tick==249){drag((GuiScreenConfig)mc.screen,panel,0);measureGain();}
                    if(tick==261){
                        check(gain.startsWith("wdgain/0/"),"mute "+gain);
                        drag((GuiScreenConfig)mc.screen,panel,37);measureGain();
                    }
                    if(tick==315) {
                        check(gain.startsWith("wdgain/37/"),"unmute "+gain);
                        check(skipped>0 && stopped>0 && stopped-skipped<200,"failed movie skip "+s);
                        check(s.mode()==net.montoyo.wd.gal.StoryState.Mode.STOP,"unexpected input after movie");
                    }
                }
                if(tick==240)use(mc,wall.offset(2,1,0),true);
                if(tick==(CONTROLS?270:250)){
                    check(mc.screen instanceof GuiScreenConfig,"no settings during game");
                    mc.setScreen(null);
                    log("OK game still attached after opening settings");
                }
            }
            if(tick%40==0){
                browser.executeJavaScript("""
                    document.title='wdgame/'+typeof WebAssembly.promising+'/'+crossOriginIsolated+'/'+typeof FS+'/'+(typeof FS==='object'?FS.readdir('/savedata').length:0)+'/'+document.body.innerText.substring(0,75)+'/'+(document.querySelector('canvas')?.width||0)+'/'+Date.now()
                    """,browser.getURL(),0);
                if(tick%80==0)snap(mc,"wd-state");
            }
            if(!KeyboardTest.ACTIVATE&&tick%35==0&&tick<250){browser.sendMousePress(310,146,0);browser.sendMouseRelease(310,146,0);}
            if(tick<330)return false;
            log("progress "+progress);
            snap(mc,"wd-running");
            check(progress.startsWith("wdgame/function/true/object/"),"no JSPI or engine FS");
            check(Integer.parseInt(progress.split("/")[4])>2,"game did not start");
            if(KeyboardTest.ACTIVATE)check(browser.storyState!=null,"no engine state after blank navigation");
            log("OK game writes to its own save space");
            if(Boolean.getBoolean("wdtest.branch")){
                tap(browser,52,125);
                step=40;tick=0;return false;
            }
        }else if(step==40){
            if(tick==110)tap(browser,295,240);
            if(tick==126){
                browser.executeJavaScript("window.addEventListener('keydown',e=>{document.title='wdgame/key/'+e.code+'/'+e.ctrlKey},{once:true,capture:true})",browser.getURL(),0);
                browser.setFocus(true);browser.sendMouseMove(2,2);browser.sendKeyPress(341,0,2);
            }
            if(tick%150==0){snap(mc,"wd-scene");log("step "+tick);}
            if(browser.storyState==null||!browser.storyState.voting())return false;
            browser.sendKeyRelease(341,0,0);
            log("OK locked on branch");
        }else if(step==41){
            if(tick<12)return false;
            snap(mc,"wd-branch");
            if(!vote(mc,1))return false;
            log("OK chat ballot cast");
        }else if(step==42){
            if(tick<45||browser.storyState==null||browser.storyState.voting())return false;
            snap(mc,"wd-after");
            log("OK choice applied and lock released");
            step=5;tick=0;return false;
        }else if(step==5){
            mc.setScreen(new GalMenu(null,panel,FACE));
        }else if(step==6){
            if(tick<10)return false;
            snap(mc,"wd-running-menu");
            check(click(mc,"停止游戏"),"Stop button");
            mc.setScreen(null);
        }else{
            if(tick<15||!browser.hasClosed())return false;
            check(data.browser!=browser&&data.url.equals(home),"normal URL restoration");
            log("OK stop, browser closed, original page restored");
            return true;
        }
        step++;tick=0;return false;
    }
}
