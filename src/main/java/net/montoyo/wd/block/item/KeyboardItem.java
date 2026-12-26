// Recovered for KrkrCraft from the installed WebDisplays REMASTER 2.1.0 (MIT).
package net.montoyo.wd.block.item;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.montoyo.wd.block.KeyboardBlockLeft;
import net.montoyo.wd.block.KeyboardBlockRight;
import net.montoyo.wd.registry.BlockRegistry;

public class KeyboardItem extends BlockItem {
    public KeyboardItem(Block block, Properties properties) {
        super(block, properties);
    }

    @Override
    protected boolean placeBlock(BlockPlaceContext ctx, BlockState leftState) {
        Direction facing = ctx.getHorizontalDirection();
        Direction step = KeyboardBlockLeft.mapDirection(facing);
        BlockPos clicked = ctx.getClickedPos();
        BlockState left = leftState.setValue(KeyboardBlockLeft.FACING, facing);
        BlockState right = BlockRegistry.blockKbRight.get().defaultBlockState().setValue(KeyboardBlockRight.FACING, facing);
        for (BlockPos origin : new BlockPos[]{clicked, clicked.relative(step.getOpposite())}) {
            BlockPos second = origin.relative(step);
            if (!canPlaceHalf(ctx, origin, left) || !canPlaceHalf(ctx, second, right)) continue;
            Level level = ctx.getLevel();
            BlockState oldRight = level.getBlockState(second);
            BlockState oldLeft = level.getBlockState(origin);
            if (!level.setBlock(second, right, 11)) return false;
            if (level.getBlockState(origin).equals(oldLeft) && level.getBlockState(second).equals(right)
                    && level.setBlock(origin, left, 11)) return true;
            // A neighbour update or placement hook can cancel the second write.
            if (level.getBlockState(second).equals(right)) level.setBlock(second, oldRight, 11);
            return false;
        }
        return false;
    }

    private static boolean canPlaceHalf(BlockPlaceContext ctx, BlockPos pos, BlockState half) {
        Level level = ctx.getLevel();
        if (level.isOutsideBuildHeight(pos) || !level.getWorldBorder().isWithinBounds(pos)
                || !level.hasChunkAt(pos)) return false;
        BlockState prior = level.getBlockState(pos);
        if (!prior.isAir() && (!pos.equals(ctx.getClickedPos()) || !prior.canBeReplaced(ctx))) return false;
        var player = ctx.getPlayer();
        if (player != null && !player.mayUseItemAt(pos, ctx.getClickedFace(), ctx.getItemInHand())) return false;
        return half.canSurvive(level, pos)
                && level.isUnobstructed(half, pos, player == null ? CollisionContext.empty() : CollisionContext.of(player));
    }
}
