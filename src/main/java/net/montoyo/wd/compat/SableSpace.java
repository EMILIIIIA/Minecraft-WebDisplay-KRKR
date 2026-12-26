package net.montoyo.wd.compat;

import dev.ryanhcode.sable.companion.ClientSubLevelAccess;
import dev.ryanhcode.sable.companion.SableCompanion;
import dev.ryanhcode.sable.companion.math.Pose3d;
import dev.ryanhcode.sable.mixinterface.clip_overwrite.LevelPoseProviderExtension;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/** Optional API boundary. Only loaded when Sable is present. */
final class SableSpace {
    private static final SableCompanion API = SableCompanion.INSTANCE;

    static Vec3 world(Level level, BlockPos anchor, Vec3 point) {
        var sub = API.getContaining(level, anchor);
        return sub == null ? point : sub.logicalPose().transformPosition(point);
    }

    static Vec3 eye(Entity entity, float partial) {
        return API.getEyePositionInterpolated(entity, partial);
    }

    static ScreenSpace.Frame frame(Level level, BlockPos anchor, float partial) {
        if (!(API.getContaining(level, anchor) instanceof ClientSubLevelAccess sub))
            return ScreenSpace.Frame.WORLD;
        var pose = new Pose3d(sub.renderPose(partial));
        return new ScreenSpace.Frame() {
            public Vec3 local(Vec3 point) { return pose.transformPositionInverse(point); }
            public Vec3 world(Vec3 point) { return pose.transformPosition(point); }
        };
    }

    static BlockHitResult clip(Level level, ClipContext context, float partial) {
        // Match Sable's GameRenderer pick. Level.clip already returns a plot-local BlockHitResult.
        if (!(level instanceof LevelPoseProviderExtension poses)) return level.clip(context);
        poses.sable$pushPoseSupplier(sub -> ((ClientSubLevelAccess)sub).renderPose(partial));
        try {
            return level.clip(context);
        } finally {
            poses.sable$popPoseSupplier();
        }
    }
}
