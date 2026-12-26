package net.montoyo.wd.gal;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.HitResult;
import net.montoyo.wd.WebDisplays;
import net.montoyo.wd.block.ScreenBlock;
import net.montoyo.wd.client.ClientProxy;
import net.montoyo.wd.compat.ScreenSpace;
import net.montoyo.wd.core.ScreenRights;
import net.montoyo.wd.entity.ScreenBlockEntity;
import net.montoyo.wd.entity.ScreenData;
import net.montoyo.wd.net.WDNetworkRegistry;
import net.montoyo.wd.net.server_bound.C2SMessageScreenCtrl;
import net.montoyo.wd.registry.ItemRegistry;
import net.montoyo.wd.utilities.Multiblock;
import net.montoyo.wd.utilities.browser.WDClientBrowser;
import net.montoyo.wd.utilities.data.BlockSide;
import net.montoyo.wd.utilities.math.Vector3i;
import net.montoyo.wd.utilities.serialization.TypeData;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.MovementInputUpdateEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import org.lwjgl.glfw.GLFW;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** An explicit, per-client keyboard grab. Never follows the crosshair after activation. */
@EventBusSubscriber(modid="webdisplays",value=Dist.CLIENT)
public final class RemoteInput {
    private RemoteInput(){}
    private static final Map<Integer,Integer> held=new LinkedHashMap<>();
    private static Target target;
    private static boolean rightDown,paused;

    private record Target(ScreenBlockEntity panel, BlockSide side, ScreenData data,
                          WDClientBrowser browser, GalClient.Slot game) {
        boolean available(Minecraft mc){
            if(mc.player==null||mc.level==null||mc.getConnection()==null||panel.getLevel()!=mc.level
                    ||panel.isRemoved()||!panel.isLoaded()||panel.getScreen(side)!=data
                    ||!mc.player.getMainHandItem().is(ItemRegistry.GAL_REMOTE.get())
                    ||(data.rightsFor(mc.player)&ScreenRights.INTERACT)==0
                    ||!ScreenSpace.near(mc.player,panel.getBlockPos(),64))return false;
            // A crashed VM may recreate its view while the same room stays open.
            // Do not redirect input to an unrelated URL, room or replacement panel.
            if(game!=null)return game.browser!=null&&game.browser==data.browser&&!game.browser.isReleased()
                    &&game.browser.gameInput==game&&!game.failed&&game.incoming==null&&game.state!=null
                    &&!game.state.voting()&&game.state.mode()!=StoryState.Mode.BLOCK;
            return data.browser==browser&&!browser.isReleased()&&browser.gameInput==null;
        }
        void send(GalAction a){
            if(game!=null){game.remote(a);return;}
            var action=switch(a.kind()){
                case DOWN -> TypeData.Action.PRESS;
                case UP -> TypeData.Action.RELEASE;
                case TYPE -> TypeData.Action.TYPE;
                default -> throw new IllegalArgumentException();
            };
            String batch=WebDisplays.GSON.toJson(List.of(new TypeData(action,a.arg(),a.modifiers(),a.x())));
            WDNetworkRegistry.sendToServer(C2SMessageScreenCtrl.type(panel,side,batch,panel.getBlockPos()));
        }
    }
    private static Target select(Minecraft mc){
        var hit=ClientProxy.raycast(64);
        if(hit.getType()==HitResult.Type.BLOCK&&mc.level.getBlockState(hit.getBlockPos()).getBlock() instanceof ScreenBlock){
            var pos=new Vector3i(hit.getBlockPos());
            var side=BlockSide.values()[hit.getDirection().ordinal()];
            Multiblock.findOrigin(mc.level,pos,side,null);
            if(mc.level.getBlockEntity(pos.toBlock()) instanceof ScreenBlockEntity panel){
                var data=panel.getScreen(side);
                if(data!=null&&data.browser instanceof WDClientBrowser browser){
                    var game=browser.gameInput instanceof GalClient.Slot slot?slot:null;
                    return new Target(panel,side,data,browser,game);
                }
            }
            return null;
        }
        // Retain the old nearest-game shortcut. Web pages always require aiming.
        GalClient.Slot nearest=null;
        for(var slot:GalClient.slots.values()){
            if(slot.browser==null||slot.failed||slot.data==null||(slot.data.rightsFor(mc.player)&ScreenRights.INTERACT)==0)continue;
            if(nearest==null||slot.distance<nearest.distance)nearest=slot;
        }
        if(nearest!=null&&mc.level.getBlockEntity(nearest.offer.pos()) instanceof ScreenBlockEntity panel)
            return new Target(panel,nearest.offer.face(),nearest.data,nearest.browser,nearest);
        return null;
    }
    public static boolean active(){return target!=null;}
    public static void toggle(){
        Minecraft mc=Minecraft.getInstance();
        if(target!=null){
            release(mc);
            target=null;paused=false;
            KeyMapping.releaseAll();
            if(mc.player!=null)mc.player.displayClientMessage(Component.translatable("hud.webdisplays.remote.exit"),true);
            return;
        }
        if(mc.player==null||mc.level==null||mc.screen!=null||!mc.isWindowActive())return;
        var found=select(mc);
        if(found==null||!found.available(mc)){
            mc.player.displayClientMessage(Component.translatable(found!=null&&(found.data.rightsFor(mc.player)&ScreenRights.INTERACT)==0
                    ?"hud.webdisplays.remote.denied":"hud.webdisplays.remote.aim"),true);
            return;
        }
        KeyMapping.releaseAll();
        target=found;
        paused=false;
    }
    // Consume the physical button edge so vanilla's held-use repeat cannot toggle the remote again.
    public static boolean mouse(Minecraft mc,int button,int action){
        if(button!=GLFW.GLFW_MOUSE_BUTTON_RIGHT)return false;
        if(action==GLFW.GLFW_RELEASE){boolean consume=rightDown;rightDown=false;return consume;}
        if(action!=GLFW.GLFW_PRESS||mc.player==null||!mc.isWindowActive())return false;
        if(target==null&&(mc.screen!=null||!mc.player.getMainHandItem().is(ItemRegistry.GAL_REMOTE.get())))return false;
        if(!rightDown){rightDown=true;toggle();}
        return true;
    }
    private static boolean focused(Minecraft mc,long window){
        return target!=null&&window==mc.getWindow().getWindow()&&mc.isWindowActive()
                &&mc.screen==null&&mc.getOverlay()==null&&mc.player!=null&&mc.level!=null;
    }
    public static boolean key(long window,int key,int scan,int action,int mods){
        Minecraft mc=Minecraft.getInstance();
        if(!focused(mc,window))return false;
        if(!target.available(mc)||key<32||key>348)return true;
        if(action==GLFW.GLFW_RELEASE){
            if(held.remove(key)!=null)target.send(GalAction.physical(GalAction.Kind.UP,key,scan,mods,false));
        }else if(action==GLFW.GLFW_PRESS||action==GLFW.GLFW_REPEAT){
            boolean repeat=held.put(key,scan)!=null;
            target.send(GalAction.physical(GalAction.Kind.DOWN,key,scan,mods,repeat));
        }
        return true;
    }
    public static boolean character(long window,int point,int mods){
        Minecraft mc=Minecraft.getInstance();
        if(!focused(mc,window))return false;
        if(target.available(mc)&&point>=32&&Character.isValidCodePoint(point))
            for(char c:Character.toChars(point))target.send(GalAction.physical(GalAction.Kind.TYPE,c,0,mods,false));
        return true;
    }
    private static void release(Minecraft mc){
        if(target!=null&&mc.getConnection()!=null&&mc.level==target.panel.getLevel()
                &&!target.panel.isRemoved()&&target.panel.getScreen(target.side)==target.data
                &&(target.game!=null||target.data.browser==target.browser))
            held.forEach((k,s)->target.send(GalAction.physical(GalAction.Kind.UP,k,s,0,false)));
        held.clear();
    }
    static void reset(){target=null;held.clear();rightDown=paused=false;}
    static void tick(Minecraft mc){
        if(!mc.isWindowActive())rightDown=false;
        if(target==null)return;
        paused=!focused(mc,mc.getWindow().getWindow())||!target.available(mc);
        if(paused&&!held.isEmpty())release(mc);
    }
    private static Rect2i jade;
    private static final int HUD_MARGIN = 5;
    private static final int HUD_GAP = 4;

    // Use only this frame's tooltip. A hidden Jade overlay must leave no stale gap.
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void beginHud(RenderGuiEvent.Pre event) {
        jade = null;
    }

    public static void jadeTooltip(Rect2i rect) {
        if (rect != null && rect.getWidth() > 0 && rect.getHeight() > 0)
            jade = new Rect2i(rect.getX(), rect.getY(), rect.getWidth(), rect.getHeight());
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void hud(RenderGuiEvent.Post event) {
        if (target == null) return;
        var mc = Minecraft.getInstance();
        if (mc.screen != null || mc.options.hideGui) return;
        var gui = event.getGuiGraphics();
        Component label = Component.translatable(paused ? "hud.webdisplays.remote.paused"
                : target.game == null ? "hud.webdisplays.remote.web" : "hud.webdisplays.remote.gal");
        int half = (mc.font.width(label) + 1) / 2 + 6;
        int width = gui.guiWidth(), height = gui.guiHeight();
        float scale = Math.min(1f, (width - 2f * HUD_MARGIN) / (2 * half));
        if (scale <= 0) return;
        int radius = (int) Math.ceil(half * scale);
        int barHeight = (int) Math.ceil(16 * scale);
        int x = width / 2, y = HUD_MARGIN;
        if (jade != null) {
            int left = jade.getX() - HUD_GAP, right = jade.getX() + jade.getWidth() + HUD_GAP;
            int top = jade.getY() - HUD_GAP, bottom = jade.getY() + jade.getHeight() + HUD_GAP;
            if (x + radius > left && x - radius < right && y + barHeight > top && y < bottom) {
                // Keep the bar centred unless an unusually tall tooltip leaves insufficient space.
                if (bottom + barHeight <= height - HUD_MARGIN) y = bottom;
                else if (right + radius * 2 <= width - HUD_MARGIN) x = right + radius;
                else if (left - radius * 2 >= HUD_MARGIN) x = left - radius;
                else y = Math.max(HUD_MARGIN, height - barHeight - HUD_MARGIN);
            }
        }
        gui.pose().pushPose();
        gui.pose().translate(x, y, 0);
        gui.pose().scale(scale, scale, 1);
        gui.fill(-half, 0, half, 16, 0xd012202c);
        gui.drawCenteredString(mc.font, label, 0, 4, paused ? 0xffffc673 : 0xff8debd9);
        gui.pose().popPose();
    }
    @SubscribeEvent public static void scroll(InputEvent.MouseScrollingEvent e){
        if(target!=null&&Minecraft.getInstance().screen==null)e.setCanceled(true);
    }
    @SubscribeEvent public static void move(MovementInputUpdateEvent e){
        if(target==null)return;
        var in=e.getInput();
        in.leftImpulse=in.forwardImpulse=0;
        in.jumping=in.shiftKeyDown=in.up=in.down=in.left=in.right=false;
    }
}
