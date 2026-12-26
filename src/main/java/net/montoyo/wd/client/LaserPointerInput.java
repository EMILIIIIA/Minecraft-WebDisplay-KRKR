/*
 * Copyright (C) 2018 BARBOTIN Nicolas
 */

// Recovered for KrkrCraft from the installed WebDisplays REMASTER 2.1.0 (MIT).
package net.montoyo.wd.client;

import javax.annotation.Nullable;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult.Type;
import net.montoyo.wd.block.ScreenBlock;
import net.montoyo.wd.config.ClientConfig;
import net.montoyo.wd.controls.builtin.ClickControl;
import net.montoyo.wd.controls.builtin.LaserControl.ControlType;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.montoyo.wd.entity.ScreenBlockEntity;
import net.montoyo.wd.entity.ScreenData;
import net.montoyo.wd.core.ScreenRights;
import net.montoyo.wd.utilities.browser.WDClientBrowser;
import net.montoyo.wd.utilities.math.Vector2i;
import net.montoyo.wd.net.WDNetworkRegistry;
import net.montoyo.wd.net.server_bound.C2SMessageScreenCtrl;
import net.montoyo.wd.client.renderers.LaserPointerRenderer;
import net.montoyo.wd.utilities.Multiblock;
import net.montoyo.wd.utilities.data.BlockSide;
import net.montoyo.wd.utilities.math.Vector3i;

/** Client-only pointer state. Never resolve the browser or local player during item registration. */
@OnlyIn(Dist.CLIENT)
public final class LaserPointerInput {
    private LaserPointerInput() {}

    // Capture by physical button. An UP belongs to the browser and the mapping used for its DOWN.
    private record Capture(ScreenBlockEntity screen, BlockSide side, ScreenData face,
                           WDClientBrowser browser, int wdButton, boolean web) {
        boolean sameFace(Minecraft mc) {
            return mc.level != null && screen.getLevel() == mc.level && !screen.isRemoved()
                && screen.getScreen(side) == face;
        }
    }

    private static final Capture[] held = new Capture[2];
    private static WDClientBrowser aimed;
    private static int sentX, sentY;
    private static long lastPointPacket;

    private static boolean connected(Minecraft mc) {
        var connection = mc.getConnection();
        return mc.player != null && connection != null && connection.getConnection().isConnected();
    }

    private record Hit(ScreenBlockEntity screen, BlockSide side, ScreenData face,
                       WDClientBrowser view, Vector2i pixel) {}

    @Nullable
    private static Hit trace(Minecraft mc) {
        if (mc.level == null || !mc.isWindowActive() || mc.getOverlay() != null || !connected(mc)) return null;
        BlockHitResult result = ClientProxy.raycast(64.0);
        if (result.getType() != Type.BLOCK || !(mc.level.getBlockState(result.getBlockPos()).getBlock() instanceof ScreenBlock)) return null;
        Vector3i origin = new Vector3i(result.getBlockPos());
        BlockSide side = BlockSide.values()[result.getDirection().ordinal()];
        Multiblock.findOrigin(mc.level, origin, side, null);
        if (!(mc.level.getBlockEntity(origin.toBlock()) instanceof ScreenBlockEntity screen)
                || !screen.isLoaded() || screen.isRemoved()) return null;
        ScreenData face = screen.getScreen(side);
        if (face == null || !(face.browser instanceof WDClientBrowser view) || view.isReleased()
                || (face.rightsFor(mc.player) & ScreenRights.INTERACT) == 0) return null;
        Vector2i hit = screen.pointerPixel(side, result.getLocation());
        return hit == null ? null : new Hit(screen, side, face, view, hit);
    }

    private static void stopAiming() {
        if (aimed != null) aimed.endLaser();
        aimed = null;
    }

    // Follow the render pose locally. Send the latest sample, including the
    // final pixel of a short movement, at most once every 50 ms per view.
    private static void aim(@Nullable Hit hit) {
        if (hit == null) { stopAiming(); return; }
        boolean entered = aimed != hit.view;
        if (entered) {
            stopAiming();
            aimed = hit.view;
        }
        int x = hit.pixel.x, y = hit.pixel.y;
        aimed.laser(hit.face, x, y, true);
        long now = net.minecraft.Util.getMillis();
        long interval = sentX == x && sentY == y ? 450L : 50L;
        if (entered || now - lastPointPacket >= interval) {
            lastPointPacket = now;
            sentX = x; sentY = y;
            WDNetworkRegistry.sendToServer(C2SMessageScreenCtrl.laserMove(hit.screen, hit.side, hit.pixel));
        }
    }

    public static void frame(Minecraft mc) {
        if (LaserPointerRenderer.isOn()) aim(trace(mc));
        else stopAiming();
    }

    private static void pressAtPointer(Minecraft mc, int physicalButton) {
        Hit hit = trace(mc);
        aim(hit);
        if (hit == null) return;
        // WebDisplays uses 1 for primary and 0 for secondary. GLFW uses the opposite order.
        int button = ClientConfig.Input.switchButtons ? physicalButton : 1 - physicalButton;
        held[physicalButton] = new Capture(hit.screen, hit.side, hit.face, hit.view, button, hit.view.gameInput == null);
        hit.screen.handleMouseEvent(hit.side, ClickControl.ControlType.DOWN, hit.pixel, button);
        // The Gal browser sends the ordered, atomic click through GalClient.
        if (hit.view.gameInput == null)
            WDNetworkRegistry.sendToServer(C2SMessageScreenCtrl.laserDown(hit.screen, hit.side, hit.pixel, button));
    }

    private static void release(Minecraft mc, int button) {
        Capture target = held[button];
        held[button] = null;
        if (target == null || !target.sameFace(mc)) return;
        if (target.face.browser == target.browser)
            target.screen.handleMouseEvent(target.side, ClickControl.ControlType.UP, null, target.wdButton);
        if (connected(mc) && target.web)
            WDNetworkRegistry.sendToServer(C2SMessageScreenCtrl.laserUp(target.screen, target.side, target.wdButton));
    }

    public static void tick(Minecraft mc) {
        if (!mc.isWindowActive() || mc.getOverlay() != null || !connected(mc)) {
            deselect(mc);
            return;
        }
        for (int i = 0; i < held.length; i++) {
            Capture target = held[i];
            if (target != null && (!target.sameFace(mc) || target.face.browser != target.browser))
                release(mc, i);
        }
    }

    public static void deselect(Minecraft mc) {
        for (int i = 0; i < held.length; i++) release(mc, i);
        stopAiming();
    }

    // Both the NeoForge input event and the optional mouse mixin use this path.
    public static boolean handleButton(Minecraft mc, int button, int action) {
        if (button < 0 || button >= held.length) return false;
        if (action == 0 && held[button] != null) {
            release(mc, button);
            return true;
        }
        if (action != 1 || !LaserPointerRenderer.isOn()) return false;
        // Preserve the normal, reach-limited block interaction for Shift + right click.
        if (button == 1 && mc.player.isShiftKeyDown() && mc.hitResult instanceof BlockHitResult hit
                && hit.getType() == Type.BLOCK && mc.level.getBlockState(hit.getBlockPos()).getBlock() instanceof ScreenBlock)
            return false;
        press(true, button);
        return true;
    }

    public static void press(boolean down, int button) {
        if (button < 0 || button >= held.length) return;
        Minecraft mc = Minecraft.getInstance();
        if (!down) release(mc, button);
        else if (held[button] == null) pressAtPointer(mc, button);
    }

    public static boolean isOn() {
        return held[0] != null || held[1] != null;
    }

    public static void receive(ScreenBlockEntity tes, BlockSide side, ControlType type, @Nullable Vector2i coord, int button) {
        var face = tes.getScreen(side);
        if (face == null || face.browser == null || tes.isRemoved() || !tes.isLoaded()) return;
        if (face.browser instanceof WDClientBrowser view) {
            if (type == ControlType.MOVE) {
                if (coord != null) view.laser(face, coord.x, coord.y, false);
                return;
            }
            // A delayed web click must not become input to a newly opened Gal.
            if (view.gameInput != null || view.isReleased()) return;
        }
        switch (type) {
            case MOVE -> tes.handleMouseEvent(side, ClickControl.ControlType.MOVE, coord, -1);
            case UP -> tes.handleMouseEvent(side, ClickControl.ControlType.UP, coord, button);
            case DOWN -> tes.handleMouseEvent(side, ClickControl.ControlType.DOWN, coord, button);
        }
    }
}
