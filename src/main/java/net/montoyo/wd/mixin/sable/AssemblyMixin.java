package net.montoyo.wd.mixin.sable;

import dev.ryanhcode.sable.api.SubLevelAssemblyHelper.AssemblyTransform;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.montoyo.wd.entity.SableAssembly;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Wait for all the destination block entities to exist before restoring references between them. */
@Pseudo
@Mixin(targets = "dev.ryanhcode.sable.api.SubLevelAssemblyHelper", remap = false)
abstract class AssemblyMixin {
    @Inject(method = "moveBlocks", at = @At("RETURN"), remap = false)
    private static void webdisplayKrkr$afterMove(ServerLevel source, AssemblyTransform transform,
                                                  Iterable<BlockPos> blocks, CallbackInfo ci) {
        SableAssembly.afterMove(transform, blocks);
    }
}
