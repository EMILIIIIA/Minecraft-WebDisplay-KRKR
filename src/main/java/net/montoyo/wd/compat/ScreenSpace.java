package net.montoyo.wd.compat;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.montoyo.wd.entity.ScreenData;
import net.montoyo.wd.utilities.data.BlockSide;
import net.neoforged.fml.ModList;

/** Block lookups and packets stay in storage coordinates. Only geometric queries cross spaces. */
public final class ScreenSpace {
    private static final boolean SABLE = ModList.get().isLoaded("sable");
    private ScreenSpace() {}

    public static Vec3 center(BlockPos origin, BlockSide face, ScreenData data) {
        double w = (data.size.x - 1) * 0.5;
        double h = (data.size.y - 1) * 0.5;
        return origin.getCenter().add(
                face.forward.x * 0.5 + face.right.x * w + face.up.x * h,
                face.forward.y * 0.5 + face.right.y * w + face.up.y * h,
                face.forward.z * 0.5 + face.right.z * w + face.up.z * h);
    }

    // Lookup by the owning block. A point on its exterior face may lie outside the plot.
    public static Vec3 world(Level level, BlockPos anchor, Vec3 point) {
        return SABLE && level != null ? SableSpace.world(level, anchor, point) : point;
    }

    public static double distanceSquared(Level level, BlockPos pos, ScreenData face, Vec3 eye) {
        return eye.distanceToSqr(world(level, pos, center(pos, face.side, face)));
    }

    public static Vec3 blockCenter(Level level, BlockPos pos) {
        return world(level, pos, pos.getCenter());
    }

    public static boolean near(Entity viewer, BlockPos pos, double radius) {
        return viewer.blockPosition().getCenter().distanceToSqr(blockCenter(viewer.level(), pos)) < radius * radius;
    }

    public static float pickTime(float partial) {
        return SABLE ? partial : 1.0f;
    }

    public static Vec3 eye(Entity entity, float partial) {
        return SABLE ? SableSpace.eye(entity, partial) : entity.getEyePosition(partial);
    }

    public static BlockHitResult clip(Level level, ClipContext context, float partial) {
        return SABLE ? SableSpace.clip(level, context, partial) : level.clip(context);
    }

    /** Snapshot at rendering time so the click ray uses the same pose as the displayed frame. */
    public interface Frame {
        Frame WORLD = new Frame() {};
        default Vec3 local(Vec3 point) { return point; }
        default Vec3 world(Vec3 point) { return point; }
    }

    public static Frame frame(Level level, BlockPos anchor, float partial) {
        return SABLE && level != null ? SableSpace.frame(level, anchor, partial) : Frame.WORLD;
    }
}
