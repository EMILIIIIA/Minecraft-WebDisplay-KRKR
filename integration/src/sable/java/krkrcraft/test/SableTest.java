package krkrcraft.test;

import com.cinemamod.mcef.MCEF;
import dev.ryanhcode.sable.api.SubLevelAssemblyHelper;
import dev.ryanhcode.sable.api.SubLevelAssemblyHelper.AssemblyTransform;
import dev.ryanhcode.sable.api.physics.handle.RigidBodyHandle;
import dev.ryanhcode.sable.companion.math.BoundingBox3i;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.phys.Vec3;
import net.montoyo.wd.WebDisplays;
import net.montoyo.wd.block.KeyboardBlockLeft;
import net.montoyo.wd.client.ClientProxy;
import net.montoyo.wd.client.gui.GuiKeyboard;
import net.montoyo.wd.compat.ScreenSpace;
import net.montoyo.wd.entity.KeyboardBlockEntity;
import net.montoyo.wd.entity.ScreenBlockEntity;
import net.montoyo.wd.entity.ScreenData;
import net.montoyo.wd.utilities.data.BlockSide;
import net.montoyo.wd.utilities.math.Vector2i;
import org.joml.Quaterniond;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.concurrent.CompletableFuture;

/** Real Sable storage, physics and client render path. Only compiled with -PtestSable=true. */
public final class SableTest implements KeyboardTest.Scenario {
    private static final BlockSide FACE = BlockSide.SOUTH;
    private final ArrayList<BlockPos> moved = new ArrayList<>();
    private BlockPos anchor, kb, returned;
    private ServerSubLevel ship;
    private Vector3d start;
    private volatile String click = "";
    private int stage, ticks;
    private GuiKeyboard gui;
    private CompletableFuture<Void> work = CompletableFuture.completedFuture(null);

    private static void check(boolean ok, String text) { if (!ok) throw new AssertionError(text); }
    private static void log(String text) { System.out.println("WD_TEST AERO " + text); }

    private static void pair(ServerLevel level, BlockPos keyboard, BlockPos screen, BlockSide face) {
        var keys = (KeyboardBlockEntity) level.getBlockEntity(keyboard);
        check(keys != null && keys.getConnectedScreenEx() == level.getBlockEntity(screen)
                && keys.getScreenSide() == face && keys.getConnectedScreenEx()!=null,"link " + keyboard + " -> " + screen);
    }

    @Override
    public BlockPos publish(ServerLevel level, BlockPos wall) {
        var blocks = new ArrayList<BlockPos>();
        for (int x=0;x<4;x++) for (int y=0;y<3;y++) blocks.add(wall.offset(x,y,0));
        ship=SubLevelAssemblyHelper.assembleBlocks(level,wall,blocks,new BoundingBox3i(wall,wall.offset(3,2,0)));
        anchor=ship.getPlot().getCenterBlock();
        log("peer screen at " + anchor);
        return anchor;
    }

    private void assemble(ServerLevel level, BlockPos wall, BlockPos keys) {
        var roof=wall.above(2);
        var state=level.getBlockState(roof);
        level.setBlockAndUpdate(roof,state.setValue(net.montoyo.wd.block.ScreenBlock.hasTE,true));
        var top=(ScreenBlockEntity)level.getBlockEntity(roof);
        top.addScreen(BlockSide.TOP,new Vector2i(4,1),new Vector2i(640,160),level.players().getFirst(),true).url="about:blank";
        var blocks = new ArrayList<BlockPos>();
        for (int x=0;x<4;x++) for (int y=0;y<3;y++) blocks.add(wall.offset(x,y,0));
        blocks.add(keys); blocks.add(keys.east());
        blocks.add(keys.below()); blocks.add(keys.east().below());
        ship = SubLevelAssemblyHelper.assembleBlocks(level, wall, blocks,
                new BoundingBox3i(wall.north(), wall.offset(3,2,0)));
        anchor = ship.getPlot().getCenterBlock();
        kb = anchor.offset(keys.subtract(wall));
        for (var pos: blocks) moved.add(anchor.offset(pos.subtract(wall)));
        pair(level,kb,anchor,FACE);
        check(ScreenSpace.near(level.players().getFirst(),anchor,64),"server distance");
        log("OK assembled and linked " + anchor);
    }

    private void move(double dx) {
        var pose = ship.logicalPose();
        if (start==null) start = new Vector3d(pose.position());
        RigidBodyHandle.of(ship).teleport(new Vector3d(start).add(dx,0.04,0),new Quaterniond().rotateY(0.39));
        log("move " + dx);
    }

    private void disassemble(ServerLevel level, BlockPos wall) {
        returned = wall.east(2);
        var tr = new AssemblyTransform(anchor,returned,-1,Rotation.CLOCKWISE_90,level);
        SubLevelAssemblyHelper.moveBlocks(level,tr,moved);
        pair(level,tr.apply(kb),returned,BlockSide.WEST);
        var right = tr.apply(kb.east());
        check(KeyboardBlockLeft.getTileEntity(level.getBlockState(right),level,right)==level.getBlockEntity(tr.apply(kb)),
                "rotated keyboard");
        var roof=(ScreenBlockEntity)level.getBlockEntity(returned.above(2).south(3));
        var top=roof==null?null:roof.getScreen(BlockSide.TOP);
        check(top!=null && top.size.x==1 && top.size.y==4 && top.rotation.isVertical && top.resolution.x==160
                && top.resolution.y==640,"rotated horizontal screen");
        log("OK rotated disassembly, keyboard, wall and horizontal faces");
    }

    public boolean step(Minecraft mc,BlockPos wall,BlockPos keys) {
        if (!work.isDone()) return false;
        work.join();
        if (stage==9) {
            if (mc.screen instanceof net.minecraft.client.gui.screens.TitleScreen && mc.getOverlay()==null
                    && net.montoyo.wd.utilities.browser.WDClientBrowser.openViewCount()==0 && ++ticks>=10) {
                log("OK quit with no native views");
                mc.createWorldOpenFlows().openWorld(KeyboardTest.WORLD,()->{throw new AssertionError("reopen");});
                stage=10;
                ticks=0;
            }
            return false;
        }
        if (stage==10 && (mc.level==null || mc.player==null || mc.screen!=null)) return false;
        var server=mc.getSingleplayerServer();
        var level=mc.level;
        if (++ticks > 165) throw new AssertionError("Sable timeout " + stage);
        if (stage==0) {
            MCEF.getClient().addDisplayHandler(new org.cef.handler.CefDisplayHandlerAdapter(){
                @Override public void onTitleChange(org.cef.browser.CefBrowser browser,String title) {
                    if (title.startsWith("wdpixel/")) click=title;
                }
            });
            work=CompletableFuture.runAsync(()->assemble(server.overworld(),wall,keys),server);
        } else if (stage==1) {
            if (ticks<15) return false;
            work=CompletableFuture.runAsync(()->move(0.7),server);
        } else if (stage==2) {
            if (ticks<24) return false;
            var panel=(ScreenBlockEntity)level.getBlockEntity(anchor);
            ScreenData data=panel==null?null:panel.getScreen(FACE);
            if (ticks%60==0) log("waiting for client face at " + ScreenSpace.blockCenter(level,anchor));
            if (data==null) return false;
            Vec3 center=ScreenSpace.world(level,anchor,ScreenSpace.center(anchor,FACE,data));
            Vec3 ray=center.add(0,0.37,0).subtract(mc.player.getEyePosition());
            mc.player.setYRot((float)Math.toDegrees(Math.atan2(-ray.x,ray.z)));
            mc.player.setXRot((float)-Math.toDegrees(Math.atan2(ray.y,ray.horizontalDistance())));
            if (data.browser==null || ticks<38) return false;
            check(WebDisplays.PROXY.distanceTo(panel,mc.player.getEyePosition())<64,"client range");
            mc.gui.getChat().clearMessages(false);
            log("OK auto-open in range " + center);
            ((org.cef.browser.CefBrowser)data.browser).executeJavaScript("""
                document.body.style='margin:0;background:#164e63;color:white;text-align:center;font:bold 36px Arial';
                document.body.innerHTML='<div style="margin-top:70px">WebDisplay-KRKR</div><div style="font-size:22px">Sable / Aeronautics</div><div style="background:#fb923c;width:12px;height:12px;position:absolute;top:calc(50% - 6px);left:calc(50% - 6px);border-radius:50%"></div>';
                window.onclick=e=>document.title='wdpixel/'+e.clientX+'/'+e.clientY;
                ""","about:blank",0);
        } else if (stage==3) {
            if (ticks<14) return false;
            var panel=(ScreenBlockEntity)level.getBlockEntity(anchor);
            var hit=ClientProxy.raycast(64);
            var pixel=new Vector2i(-1,-1);
            panel.interact(hit,p->{pixel.x=p.x;pixel.y=p.y;});
            log("laser " + hit.getLocation() + " pixel=" + pixel.x + "," + pixel.y);
            check(Math.abs(pixel.x-320)<=3 && Math.abs(pixel.y-132)<=3,"sub-block precision");
            Screenshot.grab(mc.gameDirectory,"wd-aero.png",mc.getMainRenderTarget(),msg->{});
            gui=new GuiKeyboard(panel,FACE,kb);
            mc.setScreen(gui);
            work=CompletableFuture.runAsync(()->{
                var body=RigidBodyHandle.of(ship);
                body.teleport(new Vector3d(start).add(0.25,3,0),new Quaterniond().rotateXYZ(0.21,0.33,0.17));
            },server);
        } else if (stage==4) {
            if (ticks<6) return false;
            Vec3 center=ScreenSpace.blockCenter(level,anchor);
            double lift=center.y-wall.getCenter().y;
            check(lift>0.5,"no flight " + lift);
            log("airborne with pitch, yaw, roll. Lift " + lift);
            Screenshot.grab(mc.gameDirectory,"wd-flight.png",mc.getMainRenderTarget(),msg->{});
            check(mc.screen==gui,"keyboard closed");
            gui.mouseClicked(gui.width*0.5,gui.height*0.5,0);
            gui.mouseReleased(gui.width*0.5,gui.height*0.5,0);
        } else if (stage==5) {
            if (click.isEmpty()) return false;
            log("browser click " + click);
            var values=click.split("/");
            check(Math.abs(Integer.parseInt(values[1])-320)<=4 && Math.abs(Integer.parseInt(values[2])-180)<=4,"keyboard pixel");
            mc.setScreen(null);
            work=CompletableFuture.runAsync(()->move(42),server);
        } else if (stage==6) {
            if (ticks<18) return false;
            var panel=(ScreenBlockEntity)level.getBlockEntity(anchor);
            if (panel!=null && (panel.isLoaded() || panel.getScreen(FACE).browser!=null)) return false;
            log("OK distant view closed");
            work=CompletableFuture.runAsync(()->move(0.7),server);
        } else if (stage==7) {
            if (ticks<20) return false;
            var panel=(ScreenBlockEntity)level.getBlockEntity(anchor);
            if (panel==null || panel.getScreen(FACE)==null || panel.getScreen(FACE).browser==null) return false;
            log("OK reopened");
        } else if (stage==8) {
            if (ticks<5) return false;
            mc.level.disconnect();
            mc.disconnect(new net.minecraft.client.gui.screens.TitleScreen());
        } else if (stage==10) {
            if (ticks<24) return false;
            if (!(level.getBlockEntity(anchor) instanceof ScreenBlockEntity panel) || panel.getScreen(FACE)==null
                    || panel.getScreen(FACE).browser==null) return false;
            work=CompletableFuture.runAsync(()->{
                pair(server.overworld(),kb,anchor,FACE);
                log("OK persisted plot, browser and link after save/reload");
                disassemble(server.overworld(),wall);
            },server);
        } else {
            if (ticks<15) return false;
            if (!(level.getBlockEntity(returned) instanceof ScreenBlockEntity panel) || panel.getScreen(BlockSide.WEST)==null) return false;
            if (!(level.getBlockEntity(returned.above(2).south(3)) instanceof ScreenBlockEntity floor)
                    || floor.getScreen(BlockSide.TOP)==null) return false;
            log("OK ground screen restored on client");
            return true;
        }
        ticks=0;
        stage++;
        return false;
    }
}
