/*
 * Copyright (C) 2019 BARBOTIN Nicolas
 * KrkrCraft keyboard camera changes, 2026-12-25.
 */
package net.montoyo.wd.client.gui.camera;

import net.montoyo.wd.compat.ScreenSpace;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.montoyo.wd.block.ScreenBlock;
import net.montoyo.wd.client.gui.GuiKeyboard;
import net.montoyo.wd.config.ClientConfig;
import net.montoyo.wd.entity.ScreenData;
import net.montoyo.wd.utilities.data.BlockSide;
import net.montoyo.wd.utilities.math.Vector2i;
import net.montoyo.wd.utilities.math.Vector3i;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/** One camera snapshot per open keyboard. No DOM focus or cursor state is shared across screens. */
public final class KeyboardCamera {
    private final Matrix4f inverse = new Matrix4f();
    private Vec3 eye;
    private ScreenSpace.Frame space = ScreenSpace.Frame.WORLD;

    public static Vec3 center(BlockPos origin, BlockSide face, ScreenData data) {
        return ScreenSpace.center(origin, face, data);
    }

    public static void updateCamera(ViewportEvent.ComputeCameraAngles event) {
        if (!ClientConfig.Input.keyboardCamera || !(Minecraft.getInstance().screen instanceof GuiKeyboard gui)) return;
        Vec3 target = gui.focusPoint();
        var entity = event.getCamera().getEntity();
        if (target == null || entity == null) return;
        float partial = (float) event.getPartialTick();
        var space = ScreenSpace.frame(entity.level(), gui.screenOrigin(), partial);
        Vec3 offset = space.world(target).subtract(ScreenSpace.eye(entity, partial));
        if (offset.lengthSqr() < 1.0e-10) return;
        if (offset.horizontalDistanceSqr() > 1.0e-10)
            event.setYaw(Mth.wrapDegrees((float)Math.toDegrees(Math.atan2(-offset.x, offset.z))));
        event.setPitch((float)-Math.toDegrees(Math.atan2(offset.y, offset.horizontalDistance())));
    }

    public static void afterLevel(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_LEVEL) return;
        if (Minecraft.getInstance().screen instanceof GuiKeyboard gui) {
            KeyboardCamera frame = gui.frame();
            frame.eye = event.getCamera().getPosition();
            frame.space = ScreenSpace.frame(Minecraft.getInstance().level, gui.screenOrigin(),
                    event.getPartialTick().getGameTimeDeltaPartialTick(false));
            // Use exactly the view and projection MC just rendered, including FOV and camera bob.
            frame.inverse.set(event.getProjectionMatrix()).mul(event.getModelViewMatrix()).invert();
        }
    }

    public Vector2i pixel(BlockPos origin, BlockSide face, ScreenData data, double nx, double ny) {
        if (eye == null || nx < 0 || nx > 1 || ny < 0 || ny > 1) return null;
        Vector3f ray = inverse.transformProject(new Vector3f((float)(nx * 2 - 1), (float)(1 - ny * 2), 0));
        Vec3 normal = new Vec3(face.forward.x, face.forward.y, face.forward.z);
        Vec3 direction = new Vec3(ray.x, ray.y, ray.z);
        Vec3 localEye = space.local(eye);
        if (space != ScreenSpace.Frame.WORLD)
            direction = space.local(eye.add(direction)).subtract(localEye);
        double denom = direction.dot(normal);
        if (!(denom < -1.0e-8)) return null;
        Vec3 relative = localEye.subtract(Vec3.atLowerCornerOf(origin));
        double distance = (Math.max(0, normal.x + normal.y + normal.z) - relative.dot(normal)) / denom;
        if (distance <= 0 || !Double.isFinite(distance)) return null;
        Vec3 hit = relative.add(direction.scale(distance));
        Vector2i pixel = new Vector2i();
        if (!ScreenBlock.hit2pixels(face, origin, new Vector3i(origin), data,
                (float)hit.x, (float)hit.y, (float)hit.z, pixel)) return null;
        int width = data.rotation.isVertical ? data.resolution.y : data.resolution.x;
        int height = data.rotation.isVertical ? data.resolution.x : data.resolution.y;
        if (width <= 0 || height <= 0) return null;
        pixel.x = Mth.clamp(pixel.x, 0, width - 1);
        pixel.y = Mth.clamp(pixel.y, 0, height - 1);
        return pixel;
    }
}
