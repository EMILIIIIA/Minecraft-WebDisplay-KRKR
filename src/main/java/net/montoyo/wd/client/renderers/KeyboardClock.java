package net.montoyo.wd.client.renderers;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.montoyo.wd.block.KeyboardBlockLeft;
import net.montoyo.wd.block.KeyboardBlockRight;
import net.montoyo.wd.entity.KeyboardBlockEntity;

/** Only the readout is dynamic. The keycaps and case stay in the baked chunk mesh. */
public final class KeyboardClock implements BlockEntityRenderer<KeyboardBlockEntity> {
    private static final ResourceLocation GLYPHS =
            ResourceLocation.fromNamespaceAndPath("webdisplays", "textures/item/kb_clock.png");
    private static final float SURFACE = 1.928F;

    private static Direction facing(KeyboardBlockEntity keyboard) {
        var state = keyboard.getBlockState();
        return state.hasProperty(KeyboardBlockLeft.FACING)
                ? state.getValue(KeyboardBlockLeft.FACING) : Direction.NORTH;
    }

    @Override public AABB getRenderBoundingBox(KeyboardBlockEntity keyboard) {
        var pos = keyboard.getBlockPos();
        return new AABB(pos).minmax(new AABB(pos.relative(KeyboardBlockLeft.mapDirection(facing(keyboard)))));
    }

    @Override public void render(KeyboardBlockEntity keyboard, float partial, PoseStack pose,
                                 MultiBufferSource buffers, int light, int overlay) {
        Level level = keyboard.getLevel();
        if (level == null || keyboard.isRemoved()) return;
        Direction facing = facing(keyboard);
        var right = keyboard.getBlockPos().relative(KeyboardBlockLeft.mapDirection(facing));
        if (!level.hasChunkAt(right)) return;
        var second = level.getBlockState(right);
        if (!(second.getBlock() instanceof KeyboardBlockRight)
                || second.getValue(KeyboardBlockRight.FACING) != facing) return;
        pose.pushPose();
        pose.translate(.5F, 0, .5F);
        pose.mulPose(Axis.YP.rotationDegrees(switch (facing) {
            case EAST -> -90F;
            case SOUTH -> 180F;
            case WEST -> 90F;
            default -> 0F;
        }));
        pose.translate(-.5F, 0, -.5F);
        pose.scale(1 / 16F, 1 / 16F, 1 / 16F);
        display(level, pose, buffers, false);
        pose.popPose();
    }

    /** Minecraft day tick 0 is 06:00. Use world time so sleep, commands and daylight lock work. */
    public static int minuteOfDay(long dayTime) {
        return (Math.floorMod(dayTime, 24000) * 60 / 1000 + 360) % 1440;
    }

    /** Coordinates share the 32-unit design space in tools/keyboard/generate.cjs. */
    public static void display(Level level, PoseStack pose, MultiBufferSource buffers, boolean remote) {
        if (level == null) return;
        int now = minuteOfDay(level.getDayTime());
        int h = now / 60, m = now % 60;
        var out = buffers.getBuffer(RenderType.entityCutoutNoCull(GLYPHS));
        var p = pose.last();
        glyph(out, p, h >= 6 && h < 18 ? 11 : 12, 25.86F, .80F);
        glyph(out, p, h / 10, 26.80F, .68F);
        glyph(out, p, h % 10, 27.51F, .68F);
        glyph(out, p, 10, 28.10F, .55F);
        glyph(out, p, m / 10, 28.56F, .68F);
        glyph(out, p, m % 10, 29.27F, .68F);
        if (remote) glyph(out, p, 13, 30.14F, .60F);
    }

    private static void glyph(VertexConsumer out, PoseStack.Pose pose, int index, float x, float w) {
        float u = index / 16f, end = (index + 1) / 16f;
        vertex(out, pose, x,     3.74F, u,   0);
        vertex(out, pose, x,     5.16F, u,   1);
        vertex(out, pose, x + w, 5.16F, end, 1);
        vertex(out, pose, x + w, 3.74F, end, 0);
    }

    private static void vertex(VertexConsumer out, PoseStack.Pose pose, float x, float z, float u, float v) {
        out.addVertex(pose, x, SURFACE, z).setColor(0xffffffff).setUv(u, v)
                .setOverlay(OverlayTexture.NO_OVERLAY).setLight(LightTexture.FULL_BRIGHT).setNormal(pose, 0, 1, 0);
    }
}
