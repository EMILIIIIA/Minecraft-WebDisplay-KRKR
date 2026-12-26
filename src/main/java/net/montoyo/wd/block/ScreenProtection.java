package net.montoyo.wd.block;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.montoyo.wd.entity.ScreenBlockEntity;
import net.montoyo.wd.utilities.Multiblock;
import net.montoyo.wd.utilities.data.BlockSide;
import net.montoyo.wd.utilities.math.Vector3i;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;

/** A screen is in use as long as it has a saved face, even when its browser is unloaded. */
@EventBusSubscriber(modid = "webdisplays")
public final class ScreenProtection {
    private ScreenProtection() {}

    // Looking up only the clicked side misses the back, edges and the middle of the wall.
    static ScreenBlockEntity anchor(Level level, BlockPos tile, BlockSide side) {
        Vector3i origin = new Vector3i(tile);
        Multiblock.findOrigin(level, origin, side, null);
        if (!(level.getBlockEntity(origin.toBlock()) instanceof ScreenBlockEntity panel) || panel.isRemoved())
            return null;
        var face = panel.getScreen(side);
        if (face == null) return null;
        Vector3i offset = new Vector3i(tile).sub(origin.x, origin.y, origin.z);
        int x = offset.dot(side.right), y = offset.dot(side.up);
        return x >= 0 && y >= 0 && x < face.size.x && y < face.size.y ? panel : null;
    }

    public static boolean active(Level level, BlockPos tile) {
        if (!(level.getBlockState(tile).getBlock() instanceof ScreenBlock)) return false;
        for (BlockSide side : BlockSide.values())
            if (anchor(level, tile, side) != null) return true;
        return false;
    }

    // Cancel before client prediction or server tool wear. The block itself also rejects
    // direct destruction, including requests that didn't arrive through this interaction.
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onAttack(PlayerInteractEvent.LeftClickBlock event) {
        Level level = event.getLevel();
        BlockPos pos = event.getPos();
        if (level.hasChunkAt(pos) && active(level, pos)) event.setCanceled(true);
    }
}
