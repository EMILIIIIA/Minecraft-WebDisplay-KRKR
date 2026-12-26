package krkrcraft.test;

import com.cinemamod.mcef.MCEF;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.montoyo.wd.WebDisplays;
import net.montoyo.wd.utilities.browser.WDClientBrowser;
import net.montoyo.wd.controls.builtin.LaserControl;
import net.montoyo.wd.net.Packet;
import net.montoyo.wd.net.server_bound.C2SMessageScreenCtrl;
import net.montoyo.wd.net.server_bound.DeactivateScreen;
import net.montoyo.wd.net.client_bound.S2CMessageScreenUpdate;
import net.montoyo.wd.net.client_bound.S2CMessageAddScreen;
import net.minecraft.network.FriendlyByteBuf;
import io.netty.buffer.Unpooled;
import net.montoyo.wd.block.*;
import net.montoyo.wd.client.gui.GuiKeyboard;
import net.montoyo.wd.config.CommonConfig;
import net.montoyo.wd.data.KeyboardData;
import net.montoyo.wd.entity.*;
import net.montoyo.wd.registry.BlockRegistry;
import net.montoyo.wd.utilities.data.BlockSide;
import net.montoyo.wd.utilities.math.*;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.common.NeoForge;

import java.nio.file.*;
import java.util.concurrent.CompletableFuture;


@Mod("wdtest")
public final class KeyboardTest {
    private static final boolean BASELINE = Boolean.getBoolean("wdtest.baseline");
    private static final BlockSide FACE = BlockSide.SOUTH;
    public interface Scenario {
        boolean step(Minecraft mc, BlockPos wall, BlockPos keys);
        BlockPos publish(net.minecraft.server.level.ServerLevel level, BlockPos wall);
    }

    static Scenario newScenario() throws ReflectiveOperationException {
        return (Scenario) Class.forName("krkrcraft.test.SableTest").getConstructor().newInstance();
    }
    private Scenario scenario;
    static final boolean ACTIVATE=Boolean.getBoolean("wdtest.activation");
    private static final boolean GAL=ACTIVATE || Boolean.getBoolean("wdtest.gal");
    private static final boolean AERO = GAL || Boolean.getBoolean("wdtest.sable");
    static final String WORLD = AERO ? "WD-Sable-"+System.currentTimeMillis() : BASELINE ? "KrkrCraft-WD-keyboard" : "KrkrCraft-WD-lifecycle";
    private int stage, ticks, exits;
    private boolean sent;
    private final long start = System.nanoTime();
    private BlockPos wall, keys;
    private ScreenBlockEntity screen;
    private ScreenData data;
    private GuiKeyboard gui;
    private CompletableFuture<Void> waitForServer;

    private float yaw, pitch;
    private volatile String page="", keysObserved="", laserObserved="";
    private int pendingRights;
    private void offCenterInput() {
        // Simulate the same asynchronous response for both builds, even on a blank test page.
        var focus=((net.montoyo.wd.utilities.browser.WDBrowser)data.browser).focusedElement();
        var obj = com.google.gson.JsonParser.parseString("{\"exists\":true,\"x\":490,\"y\":40,\"w\":80,\"h\":40}").getAsJsonObject();
        focus.handle((org.cef.browser.CefBrowser)data.browser,null,obj,false,new org.cef.callback.CefQueryCallback() {
            public void success(String text) {}
            public void success(java.nio.ByteBuffer data) {}
            public void failure(int code,String message) {throw new AssertionError(message);}
            public boolean isPersistent() {return false;}
        });
    }
    private static void log(String text) { System.out.println("WD_TEST " + text); }
    private static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); }

    public KeyboardTest() {
        if (!System.getProperty("wdtest.peer", "").isEmpty()) {new VideoPeerTest(); return;}
        NeoForge.EVENT_BUS.addListener(this::tick);
    }

    private void finish(Minecraft mc, boolean ok) {
        stage = -1;
        log(ok ? "PASS" : "FAIL");
        try { Files.writeString(Path.of("wdtest.result"),ok ? "PASS" : "FAIL"); }
        catch (Exception ex) { throw new IllegalStateException(ex); }
        mc.stop();
    }

    private void testCase(String name, Runnable fn) {
        try { fn.run(); log("OK " + name); }
        catch (RuntimeException | AssertionError problem) {
            log("REPRO " + name + " " + problem + " at " + problem.getStackTrace()[0]);
            if (!BASELINE) throw problem;
        }
    }

    private void verifyCodec(Packet packet, java.util.function.Function<FriendlyByteBuf, ? extends Packet> decoder) {
        var input=new FriendlyByteBuf(Unpooled.buffer());
        var output=new FriendlyByteBuf(Unpooled.buffer());
        try {
            packet.write(input);
            var original=input.copy();
            try {
                Packet decoded=decoder.apply(input);
                decoded.write(output);
                check(input.readableBytes()==0 && original.equals(output),"packet mismatch "+packet.type());
                if (decoded instanceof C2SMessageScreenCtrl) {
                    var field=C2SMessageScreenCtrl.class.getDeclaredField("control");
                    field.setAccessible(true);
                    var laser=(LaserControl)field.get(decoded);
                    var type=LaserControl.class.getDeclaredField("type");
                    var button=LaserControl.class.getDeclaredField("button");
                    type.setAccessible(true);
                    button.setAccessible(true);
                    if (type.get(laser)==LaserControl.ControlType.MOVE)
                        check(button.getInt(laser)==-1,"MOVE gained a button after wire decode");
                }
            } finally { original.release(); }
        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
        finally { input.release(); output.release(); }
    }

    private void verifyPointerPackets(ScreenBlockEntity panel) {
        var hit=new Vector2i(110,50);
        verifyCodec(C2SMessageScreenCtrl.laserMove(panel,FACE,hit),C2SMessageScreenCtrl::new);
        verifyCodec(S2CMessageScreenUpdate.fromControl(panel,FACE,
            new LaserControl(LaserControl.ControlType.MOVE,hit)),S2CMessageScreenUpdate::new);
        for (int b=0;b<=1;b++) {
            verifyCodec(C2SMessageScreenCtrl.laserDown(panel,FACE,hit,b),C2SMessageScreenCtrl::new);
            verifyCodec(C2SMessageScreenCtrl.laserUp(panel,FACE,b),C2SMessageScreenCtrl::new);
            verifyCodec(S2CMessageScreenUpdate.fromControl(panel,FACE,
                new LaserControl(LaserControl.ControlType.DOWN,hit,b)),S2CMessageScreenUpdate::new);
            verifyCodec(S2CMessageScreenUpdate.fromControl(panel,FACE,
                new LaserControl(LaserControl.ControlType.UP,null,b)),S2CMessageScreenUpdate::new);
        }
        verifyCodec(S2CMessageScreenUpdate.turnOff(panel.getBlockPos(),FACE),S2CMessageScreenUpdate::new);
        verifyCodec(S2CMessageScreenUpdate.turnOff(panel.getBlockPos(),null),S2CMessageScreenUpdate::new);
    }

    private WDClientBrowser firstView, secondView, rapidView;
    private volatile String looping="";
    private void startLoop(Minecraft mc, String id) throws java.io.IOException {
        // Exercise real CEF audio decoding at zero output volume with the mod's own short key click.
        String res;
        var loc=net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("webdisplays","sounds/keyboard1.ogg");
        try (var in=mc.getResourceManager().open(loc)) {
            res=java.util.Base64.getEncoder().encodeToString(in.readAllBytes());
        }
        looping="";
        ((org.cef.browser.CefBrowser)data.browser).executeJavaScript("""
            window.sample = document.createElement('audio');
            sample.loop=true; sample.muted=true; sample.volume=0;
            document.body.appendChild(sample);
            sample.src='data:audio/ogg;base64,%s';
            let n=0;
            sample.ontimeupdate=()=>{if(!sample.paused && sample.currentTime>0)document.title='wdloop/%s/'+(++n)};
            sample.play().catch(e=>document.title='wdloop/error/'+e.message);
            """.formatted(res,id),"loop fixture",0);
    }
    private boolean looping(String id) {
        if (looping.startsWith("wdloop/error")) throw new AssertionError(looping);
        if (ticks>100) throw new AssertionError("loop not started "+id+" "+looping);
        return looping.startsWith("wdloop/"+id+"/") && Integer.parseInt(looping.split("/")[2])>=2;
    }
    private double ox, oy, oz;
    private BlockPos red;

    private void verifyPlacement(Level level, net.minecraft.server.level.ServerPlayer player) {
        var item=(net.minecraft.world.item.BlockItem)net.montoyo.wd.registry.ItemRegistry.KEYBOARD.get();
        for (var facing : new Direction[]{Direction.NORTH,Direction.SOUTH,Direction.EAST,Direction.WEST}) {
            var step=KeyboardBlockLeft.mapDirection(facing);
            BlockPos at=keys.offset(4,1,0);
            for (var delta:new int[]{-1,0,1}) level.setBlockAndUpdate(at.relative(step,delta).below(),Blocks.STONE.defaultBlockState());
            var stack=new net.minecraft.world.item.ItemStack(item,5);
            var ctx=new net.minecraft.world.item.context.BlockPlaceContext(player,net.minecraft.world.InteractionHand.MAIN_HAND,
                 stack,new net.minecraft.world.phys.BlockHitResult(net.minecraft.world.phys.Vec3.atCenterOf(at.below()),
                 Direction.UP,at.below(),false)) {
                public Direction getHorizontalDirection(){return facing;}
            };
            var other=at.relative(step);
            var back=at.relative(step.getOpposite());
            level.setBlockAndUpdate(other,Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(back,Blocks.GOLD_BLOCK.defaultBlockState());
            check(!item.place(ctx).consumesAction() && level.getBlockState(at).isAir()
                && level.getBlockState(back).is(Blocks.GOLD_BLOCK) && level.getBlockState(other).is(Blocks.STONE),
                "blocked target "+facing);
            level.setBlockAndUpdate(back,Blocks.AIR.defaultBlockState());
            check(item.place(ctx).consumesAction() && level.getBlockState(back).is(BlockRegistry.KEYBOARD_BLOCK.get())
                && level.getBlockState(at).is(BlockRegistry.blockKbRight.get()) && level.getBlockState(other).is(Blocks.STONE),"fallback "+facing);
            level.setBlockAndUpdate(back,Blocks.AIR.defaultBlockState());
            level.setBlockAndUpdate(other,Blocks.AIR.defaultBlockState());
            check(item.place(ctx).consumesAction() && level.getBlockState(at).is(BlockRegistry.KEYBOARD_BLOCK.get())
                && level.getBlockState(other).is(BlockRegistry.blockKbRight.get()),"normal "+facing);
            level.setBlockAndUpdate(at,Blocks.AIR.defaultBlockState());
        }
    }

    private void verifyRedstone(Minecraft mc) {
        var d=new net.montoyo.wd.data.RedstoneCtrlData(mc.level.dimension().location(),red,"","");
        var ctrl=(net.montoyo.wd.client.gui.GuiRedstoneCtrl)d.createGui(null,mc.level);
        check(ctrl!=null && !ctrl.getTitle().getString().isEmpty(),"redstone title");
        mc.setScreen(ctrl);
        net.montoyo.wd.client.gui.controls.TextField text=ctrl.getControlByName("tfRisingEdge");
        text.setText("test.invalid");
        ctrl.onClick(new net.montoyo.wd.client.gui.controls.Button.ClickEvent(ctrl.getControlByName("btnOk")));
        check(mc.screen==null,"redstone still open");
    }

    private void verifyLaser() {
        screen.interact(new net.minecraft.world.phys.BlockHitResult(net.minecraft.world.phys.Vec3.atCenterOf(wall),
                    Direction.WEST,wall,false),point->{throw new AssertionError("missing face fired");});
        boolean[] result={false};
        screen.interact(new net.minecraft.world.phys.BlockHitResult(net.minecraft.world.phys.Vec3.atCenterOf(wall).add(0,0,0.5),
                    Direction.SOUTH,wall,false),point->result[0]=true);
        check(result[0],"valid face was ignored");
    }

    private void teleport(Minecraft mc, double dx) {
        var server=mc.getSingleplayerServer();
        server.execute(()->server.getPlayerList().getPlayers().getFirst().teleportTo(ox+dx,oy,oz));
    }

    private void checkInactiveTiles(Level level) {
        var plain = BlockRegistry.SCREEN_BLOCk.get().defaultBlockState();
        check(plain.is(net.minecraft.tags.BlockTags.MINEABLE_WITH_PICKAXE), "missing screen pickaxe tag");
        check(!plain.requiresCorrectToolForDrops(), "bare hand cannot harvest a screen");
        for (int x = 0; x < 4; x++) for (int y = 0; y < 3; y++) {
            var tile = wall.offset(x, y, 0);
            check(level.getBlockState(tile) == plain && level.getBlockEntity(tile) == null
                    && !ScreenProtection.active(level, tile), "expected an inactive screen at " + tile);
        }
    }

    private void setup(MinecraftServer server) {
        var level = server.overworld();
        var player = server.getPlayerList().getPlayers().getFirst();
        var block = BlockRegistry.SCREEN_BLOCk.get();
        if(ACTIVATE){
            for(int x=0;x<4;x++) for(int y=0;y<2;y++)
                level.setBlockAndUpdate(wall.offset(x,y,0),block.defaultBlockState());
            return;
        }

        for (int x=0; x<4; ++x) for (int y=0; y<3; ++y)
            level.setBlock(wall.offset(x,y,0), block.defaultBlockState().setValue(ScreenBlock.hasTE, x==0 && y==0), 3);
        var panel = (ScreenBlockEntity)level.getBlockEntity(wall);
        check(panel != null, "screen did not load");
        var data = panel.addScreen(FACE, new Vector2i(4,3),new Vector2i(640,360),player,!BASELINE);
        data.url = "about:blank";
        if (!BASELINE) testCase("protected active screen including edges and interior", () -> {
            for (int x = 0; x < 4; x++) for (int y = 0; y < 3; y++) {
                var tile = wall.offset(x, y, 0);
                var state = level.getBlockState(tile);
                check(!block.onDestroyedByPlayer(state, level, tile, player, false, state.getFluidState()),
                        "destruction accepted for active tile " + x + "," + y);
                check(level.getBlockState(tile).is(block) && panel.getScreen(FACE) == data,
                        "active face lost at " + x + "," + y);
            }
        });
        var left = BlockRegistry.KEYBOARD_BLOCK.get();
        var right = BlockRegistry.blockKbRight.get();
        var leftState = left.defaultBlockState().setValue(KeyboardBlockLeft.FACING,Direction.NORTH);
        var rightState = right.defaultBlockState().setValue(KeyboardBlockRight.FACING,Direction.NORTH);
        level.setBlockAndUpdate(keys.below(),Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(keys.east().below(),Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(keys.east(),rightState);
        level.setBlockAndUpdate(keys,leftState);
        var keyboard = (KeyboardBlockEntity) level.getBlockEntity(keys);
        check(keyboard != null && keyboard.connect(level,keys,leftState,new Vector3i(wall),FACE),"pairing failed");
        check(KeyboardBlockLeft.getTileEntity(rightState,level,keys.east()) == keyboard,"disconnected right half");
        if (AERO) return;
        if (!BASELINE) {
            testCase("placement 4 directions with obstruction and fallback",()->verifyPlacement(level,player));
            red=keys.west(2);
            level.setBlockAndUpdate(red.below(),Blocks.STONE.defaultBlockState());
            var state=BlockRegistry.REDSTONE_CONTROL_BLOCK.get().defaultBlockState();
            level.setBlockAndUpdate(red,state);
            var ctrl=(RedstoneControlBlockEntity)level.getBlockEntity(red);
            check(ctrl!=null && ctrl.connect(level,red,state,new Vector3i(wall),FACE),"redstone pair");
        }
        testCase("normal player key", () -> keyboard.simulateCat(player));
        var owner=data.owner;
        var mob=new net.minecraft.world.entity.decoration.ArmorStand(level,keys.getX()+0.5,keys.getY()+0.0625,keys.getZ()+0.5);
        try {
            testCase("pointer and shutdown packet codecs",()->verifyPointerPackets(panel));
            data.owner = null;
            testCase("ownerless screen codec",()->verifyCodec(new S2CMessageAddScreen(panel),S2CMessageAddScreen::new));
            testCase("ownerless player step", () -> keyboard.simulateCat(player));
            testCase("ownerless entity step", () -> keyboard.simulateCat(mob));
        } finally { data.owner = owner; }
        for (int i=0;i<64;i++) {
            left.entityInside(leftState,level,keys,mob);
            mob.setPos(keys.getX()+1.5,keys.getY()+0.0625,keys.getZ()+0.5);
            right.entityInside(rightState,level,keys.east(),mob);
            mob.setPos(keys.getX()+0.5,keys.getY()+0.0625,keys.getZ()+0.5);
        }
        log("OK physical contacts on both halves");
    }

    private void checkOrientation() {
        // Use reflection so the exact same test module can also load against the original jar.
        try {
            var center=net.montoyo.wd.client.gui.camera.KeyboardCamera.class.getMethod(
                "center",BlockPos.class,BlockSide.class,ScreenData.class);
            var sample=new ScreenData();
            sample.size=new Vector2i(4,3);
            sample.resolution=new Vector2i(640,360);
            for (var face:BlockSide.values()) {
                for (var rotation:net.montoyo.wd.utilities.data.Rotation.values()) {
                    sample.rotation=rotation;
                    var pt=(net.minecraft.world.phys.Vec3)center.invoke(null,BlockPos.ZERO,face,sample);
                    var pixel=new Vector2i();
                    check(ScreenBlock.hit2pixels(face,BlockPos.ZERO,new Vector3i(),sample,
                        (float)pt.x,(float)pt.y,(float)pt.z,pixel),"missed "+face);
                    check(pixel.x==(rotation.isVertical?180:320) && pixel.y==(rotation.isVertical?320:180),
                            "offset "+face+" "+rotation);
                }
            }
        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }

    private void tick(ClientTickEvent.Post event) {
        if (stage<0) return;
        var mc=Minecraft.getInstance();
        try {
            if ((System.nanoTime()-start)/1_000_000_000L>(GAL?235:75)) throw new AssertionError("timeout stage "+stage);
            if (stage==0 && mc.screen instanceof TitleScreen && MCEF.isInitialized() && mc.getOverlay()==null) {
                stage=1;
                check(Path.of("wdtest.result").toFile().isFile(),"not a test directory");
                if(!ACTIVATE)CommonConfig.Browser.homepage="about:blank";
                if(!AERO&&!BASELINE)mc.options.renderDistance().set(6);
                WebDisplays.INSTANCE.miniservPort=0;
                log("launch flat test world");
                var flow=mc.createWorldOpenFlows();
                if (Files.exists(Path.of("saves",WORLD,"level.dat"))) {
                    flow.openWorld(WORLD,()->finish(mc,false));
                } else {
                    var settings=new LevelSettings(WORLD,GameType.CREATIVE,false,Difficulty.PEACEFUL,true,
                            new GameRules(),WorldDataConfiguration.DEFAULT);
                    flow.createFreshLevel(WORLD,settings,new WorldOptions(100L,false,false),
                            access->access.registryOrThrow(Registries.WORLD_PRESET).getHolderOrThrow(WorldPresets.FLAT)
                                    .value().createWorldDimensions(),mc.screen);
                }
            } else if (stage==1 && mc.player!=null && mc.level!=null && mc.screen==null && ++ticks>24) {
                var pos=mc.player.blockPosition();
                wall=pos.offset(-2,0,ACTIVATE?-4:-5);
                keys=AERO ? wall.offset(1,1,-1) : pos.offset(0,0,2);
                var server=mc.getSingleplayerServer();
                stage=2;
                waitForServer=CompletableFuture.runAsync(()->setup(server),server);
            } else if (stage==2 && waitForServer!=null && waitForServer.isDone()) {
                waitForServer.join();
                if(ACTIVATE){scenario=new GalTest();stage=210;return;}
                if (!(mc.level.getBlockEntity(wall) instanceof ScreenBlockEntity panel)) return;
                if (AERO) {
                    scenario=GAL?new GalTest():newScenario();
                    stage=210;
                    return;
                }
                screen=panel;
                if (BASELINE && !sent) {
                    sent=true;
                    var server=mc.getSingleplayerServer();
                    waitForServer=CompletableFuture.runAsync(()->{
                        var host=(ScreenBlockEntity)server.overworld().getBlockEntity(wall);
                        net.montoyo.wd.net.WDNetworkRegistry.sendToNear(server.overworld(),wall,64,
                            new net.montoyo.wd.net.client_bound.S2CMessageAddScreen(host));
                    },server);
                    return;
                }
                data=panel.getScreen(FACE);
                if (data==null) return;
                if (data.browser==null) data.createBrowser(screen,false);

                log("paired real browser");
                MCEF.getClient().addDisplayHandler(new org.cef.handler.CefDisplayHandlerAdapter(){
                    @Override public void onTitleChange(org.cef.browser.CefBrowser b, String title) {
                        if(title.startsWith("wdmouse/")) page=title;
                        if(title.startsWith("wdkeys/")) keysObserved=title;
                        if(title.startsWith("wdloop/")) looping=title;
                        if(title.startsWith("wdlaser/")) laserObserved=title;
                    }
                });
                ((org.cef.browser.CefBrowser)data.browser).executeJavaScript("document.body.innerHTML='<input style=\"position:absolute;left:75%;top:12%\">';", "about:blank",0);
                stage=3;
                ticks=0;
            } else if (stage==210) {
                if (scenario.step(mc,wall,keys)) finish(mc,true);
            } else if (stage==3 && ++ticks>8) {
                ((org.cef.browser.CefBrowser)data.browser).executeJavaScript("""
                    document.body.innerHTML='<input style="position:absolute;left:55%;top:4%;width:40%;height:44%">';
                    window.presses=0;window.releases=0;
                    window.onkeydown=e=>{ if(e.key==='ArrowLeft') presses++ };
                    window.onkeyup=e=>{ if(e.key==='ArrowLeft') document.title='wdkeys/'+presses+'/'+(++releases) };
                    window.clicks=0;window.downs=0;window.ups=0;
                    window.onmousedown=e=>{downs++};window.onmouseup=e=>{ups++};
                    window.onclick=e=>document.title='wdmouse/'+(++clicks)+'/'+downs+'/'+ups+'/'+e.clientX+'/'+e.clientY;
                    ""","about:blank",0);
                gui=(GuiKeyboard)new KeyboardData(screen,FACE,keys).createGui(mc.screen,mc.level);
                check(gui!=null, "GUI creation failed");
                mc.setScreen(gui);
                stage=4; ticks=0;
            } else if (stage==4 && ++ticks>6) {
                var camera=mc.gameRenderer.getMainCamera();
                yaw=camera.getYRot(); pitch=camera.getXRot();
                testCase("auxiliary mouse",()->{gui.mouseClicked(gui.width/2.,gui.height/2.,4);gui.mouseReleased(gui.width/2.,gui.height/2.,4);});
                gui.mouseClicked(gui.width/2.,gui.height/2.,0);
                gui.mouseReleased(gui.width/2.,gui.height/2.,0);
                ((org.cef.browser.CefBrowser)data.browser).executeJavaScript("document.querySelector('input')?.focus()","about:blank",0);
                offCenterInput();
                stage=5; ticks=0;
            } else if (stage==5 && ++ticks<=22) {
                offCenterInput();
            } else if (stage==5) {
                var camera=mc.gameRenderer.getMainCamera();
                float delta=Math.abs(yaw-camera.getYRot())+Math.abs(pitch-camera.getXRot());
                testCase("focus does not turn camera",()->check(delta<0.05f,"degrees="+delta));
                testCase("one left click at center", ()->{
                    String[] fields=page.split("/");
                    check(page.startsWith("wdmouse/1/1/1/") && Math.abs(Integer.parseInt(fields[4])-320)<=2
                            && Math.abs(Integer.parseInt(fields[5])-180)<=2, "received "+page);
                });
                log("center "+page);
                gui.mouseClicked(gui.width*0.57,gui.height*0.46,0);
                gui.mouseReleased(gui.width*0.57,gui.height*0.46,0);
                stage=55; ticks=0;
            } else if (stage==55 && ++ticks>12) {
                var camera=mc.gameRenderer.getMainCamera();
                float delta=Math.abs(yaw-camera.getYRot())+Math.abs(pitch-camera.getXRot());
                testCase("off-center click with stable view", ()->{
                    String[] fields=page.split("/");
                    check(page.startsWith("wdmouse/2/2/2/") && Integer.parseInt(fields[4])>320
                            && Integer.parseInt(fields[5])<180 && delta<0.05f, "received "+page+" angle delta="+delta);
                });
                log("offset "+page+" delta="+delta);
                if (!BASELINE) testCase("6 faces x 4 rotations at center",this::checkOrientation);
                gui.charTyped('a',0);
                gui.keyPressed(257,28,0);
                gui.keyReleased(257,28,0);
                gui.keyPressed(256,1,0);
                check(mc.screen==null,"Escape did not close keyboard");
                stage=6; ticks=0;
            } else if (stage==6 && ++ticks>=2) {
                ticks=0;
                var next=new GuiKeyboard(screen,FACE,keys);
                mc.setScreen(next);
                check(mc.screen==next,"opening keyboard failed");
                next.charTyped('b',0);
                if(exits%3==0) next.keyPressed(263,0,0); // close with an arrow held
                if(exits%2==0) next.keyPressed(256,1,0);
                else mc.setScreen(null);
                check(mc.screen==null,"close failed");
                if (++exits==30) {
                    log("OK 30 manual/forced exits");
                    testCase("screen side gone before open",()->check(
                        new KeyboardData(screen,BlockSide.WEST,keys).createGui(null,mc.level)==null,"stale GUI"));
                    testCase("callback before init",()->new GuiKeyboard(screen,FACE,keys).removed());
                    testCase("window loses focus on open", ()-> {
                        boolean prev=mc.isWindowActive();
                        try {
                            mc.setWindowActive(false);
                            mc.setScreen(new GuiKeyboard(screen,FACE,keys));
                        } finally {
                            mc.setWindowActive(prev);
                            if (mc.screen instanceof GuiKeyboard) mc.setScreen(null);
                        }
                    });
                    if (!BASELINE) {
                        testCase("laser valid and missing face",this::verifyLaser);
                        testCase("redstone controller from world",()->verifyRedstone(mc));
                    }
                    stage=BASELINE?7:40; ticks=0;
                }
            } else if (stage==40 && ++ticks>7) {
                var server=mc.getSingleplayerServer();
                waitForServer=CompletableFuture.runAsync(()->{
                    var ctrl=(RedstoneControlBlockEntity)server.overworld().getBlockEntity(red);
                    var tag=ctrl.saveWithoutMetadata(server.registryAccess());
                    check("http://test.invalid".equals(tag.getString("RisingEdgeURL")),"missing redstone config "+tag);
                },server);
                firstView=(WDClientBrowser)data.browser;
                check(firstView!=null,"no view before walking");
                ox=mc.player.getX(); oy=mc.player.getY(); oz=mc.player.getZ();
                startLoop(mc,"distance");
                stage=44; ticks=0;
            } else if (stage==44 && ++ticks>2 && looping("distance")) {
                log("OK looping OGG before distance exit");
                teleport(mc,49);
                stage=41; ticks=0;
            } else if (stage==41 && ++ticks>10 && waitForServer.isDone() && mc.player.getX()>ox+48) {
                waitForServer.join();
                log("OK saved redstone config");
                check(data.browser==firstView && !firstView.isReleased(),"view lost within hysteresis");
                teleport(mc,54);
                stage=42; ticks=0;
            } else if (stage==42 && mc.player.getX()>ox+53 && ++ticks>6 && firstView.hasClosed()) {
                check(data.browser==null && !screen.isLoaded() && !screen.isRemoved(),"distance cleanup without chunk unload");
                log("OK 49/54 blocks with CEF before-close");
                teleport(mc,0);
                stage=43; ticks=0;
            } else if (stage==43 && Math.abs(mc.player.getX()-ox)<1 && ++ticks>9 && data.browser!=null) {
                secondView=(WDClientBrowser)data.browser;
                check(firstView!=secondView && !secondView.isReleased(),"did not recreate");
                log("OK return to range");
                stage=7; ticks=0;
            } else if (stage==7 && ++ticks>=8) {
                if (BASELINE) {finish(mc,true); return;}
                testCase("release all held arrows on close",()->check(keysObserved.equals("wdkeys/10/10"),"received "+keysObserved));
                MaintenanceTest.serverCycles();
                log("OK MiniServ 24 loopback restart cycles with double stop");
                MaintenanceTest.clientCycles();
                log("OK MiniServ client 16 immediate and connected disconnects");
                testCase("control keys, drag XY, resize, replacement and Esc",()->MaintenanceTest.input(mc));
                testCase("no laser key, hidden item, recipe and creative search",()->MaintenanceTest.defaults(mc));
                var server=mc.getSingleplayerServer();
                waitForServer=CompletableFuture.runAsync(()->MaintenanceTest.openSettings(server,wall,0),server);
                stage=72; ticks=0;
            } else if (stage==72 && waitForServer.isDone() && ++ticks>8) {
                waitForServer.join();
                check(mc.screen instanceof net.montoyo.wd.client.gui.GuiScreenConfig,"no combined screen "+mc.screen);
                net.minecraft.client.Screenshot.grab(mc.gameDirectory,"wd-settings.png",mc.getMainRenderTarget(),msg->{});
                pendingRights=MaintenanceTest.saveSettings(mc,screen,data);
                log("OK Shift + right click with offhand item opens URL and settings");
                MaintenanceTest.prepareLaser(data);
                stage=70; ticks=0;
            } else if (stage==70 && ++ticks>6 && laserObserved.equals("wdlaser/ready")) {
                var server=mc.getSingleplayerServer();
                waitForServer=CompletableFuture.runAsync(()->{
                    var panel=(ScreenBlockEntity)server.overworld().getBlockEntity(wall);
                    check(panel.getScreen(FACE).friendRights==pendingRights,"Escape lost setting");
                    check("about:blank".equals(panel.getScreen(FACE).url),"Escape navigated away");
                },server);
                MaintenanceTest.laser(mc,wall,data);
                stage=71; ticks=0;
            } else if (stage==71 && ++ticks>=12 && waitForServer.isDone()) {
                waitForServer.join();
                log("OK real settings Esc saved on server");
                check(laserObserved.equals("wdlaser/d0,u0,d2,u2,d0,u0"),"laser DOM sequence "+laserObserved);
                log("OK laser move away, repeat, remap, item change, GUI "+laserObserved);
                var server=mc.getSingleplayerServer();
                waitForServer=CompletableFuture.runAsync(()->MaintenanceTest.openSettings(server,wall,1),server);
                stage=73; ticks=0;
            } else if (stage==73 && waitForServer.isDone() && ++ticks>6) {
                waitForServer.join();
                check(mc.screen instanceof net.montoyo.wd.client.gui.GuiScreenConfig,"laser settings");
                MaintenanceTest.confirmPage(mc);
                log("OK held laser opens settings and video draft enables sync");
                stage=74; ticks=0;
            } else if (stage==74 && ++ticks>9) {
                var server=mc.getSingleplayerServer();
                waitForServer=CompletableFuture.runAsync(()->{
                    var panel=(ScreenBlockEntity)server.overworld().getBlockEntity(wall);
                    var state=panel.getScreen(FACE);
                    check(state.url.equals("mod://webdisplays/blacklisted.html") && state.resolution.x==800
                            && state.resolution.y==360 && !state.userSyncEnabled,"combined save "+state.url+" "+state.resolution);
                    MaintenanceTest.openSettings(server,wall,2);
                },server);
                stage=75; ticks=0;
            } else if (stage==75 && waitForServer.isDone() && ++ticks>8) {
                waitForServer.join();
                check(mc.screen instanceof net.montoyo.wd.client.gui.GuiScreenConfig,"legacy item must still work");
                check(data.url.equals("mod://webdisplays/blacklisted.html") && data.resolution.x==800,"client address or size");
                log("OK server and client saved URL + 800x360, legacy configurator still works");
                mc.screen.onClose();
                if(data.browser==null) data.createBrowser(screen,false);
                secondView=(WDClientBrowser)data.browser;
                var active=new GuiKeyboard(screen,FACE,keys);
                mc.setScreen(active);
                stage=8; ticks=0;
            } else if (stage==8 && ++ticks>6) {
                check(mc.screen instanceof GuiKeyboard,"active keyboard");
                mc.screen.mouseClicked(mc.screen.width/2.0,mc.screen.height/2.0,0);
                check(mc.getConnection().hasChannel(DeactivateScreen.TYPE), "missing deactivate channel");
                net.neoforged.neoforge.network.PacketDistributor.sendToServer(new DeactivateScreen(wall, FACE, 4, 3));
                stage=9; ticks=0;
            } else if (stage==9 && ++ticks>12) {
                check(mc.screen==null,"keyboard still open after screen deactivation");
                check(secondView.hasClosed(),"disabled face still playing");
                checkInactiveTiles(mc.level);
                log("OK deactivation while holding a mouse button leaves all tiles in place");
                var server=mc.getSingleplayerServer();
                waitForServer=CompletableFuture.runAsync(()->{
                    var level=server.overworld();
                    checkInactiveTiles(level);
                    var player=server.getPlayerList().getPlayers().getFirst();
                    var hit=new net.minecraft.world.phys.BlockHitResult(wall.getCenter().add(0,0,0.5),Direction.SOUTH,wall,false);
                    player.gameMode.useItemOn(player,level,net.minecraft.world.item.ItemStack.EMPTY,
                            net.minecraft.world.InteractionHand.MAIN_HAND,hit);
                    check(ScreenProtection.active(level,wall.offset(3,2,0)),"reactivation failed");
                },server);
                stage=10; ticks=0;
            } else if (stage==10 && waitForServer.isDone() && ++ticks>6) {
                waitForServer.join();
                if (!(mc.level.getBlockEntity(wall) instanceof ScreenBlockEntity panel)) return;
                data=panel.getScreen(FACE);
                if (data==null) return;
                if (data.browser==null) data.createBrowser(panel,false);
                secondView=(WDClientBrowser)data.browser;
                check(secondView!=null,"missing final view");
                stage=11; ticks=0;
            } else if (stage==11 && ++ticks>10) {
                startLoop(mc,"logout");
                stage=14; ticks=0;
            } else if (stage==14 && ++ticks>2 && looping("logout")) {
                log("OK looping OGG before logout");
                rapidView=(WDClientBrowser)net.montoyo.wd.utilities.browser.WDBrowser.createBrowser("about:blank",false);
                stage=13;
                mc.level.disconnect();
                mc.disconnect(new TitleScreen());
                mc.setScreen(new TitleScreen());
                stage=12; ticks=0;
            } else if (stage==12 && ++ticks>12) {
                if (!secondView.hasClosed() || !rapidView.hasClosed() || WDClientBrowser.openViewCount()!=0) {
                    if (ticks>100) throw new AssertionError("orphaned views="+WDClientBrowser.openViewCount()+" screen="+secondView.hasClosed()+" new="+rapidView.hasClosed());
                    return;
                }
                check(mc.level==null && mc.screen instanceof TitleScreen,"not on title screen");
                log("OK logout silences active and newly created views, native open=0");
                finish(mc,true);
            }
        } catch (Throwable t) {
            log("stage="+stage+" "+t);
            t.printStackTrace();
            finish(mc,false);
        }
    }
}
