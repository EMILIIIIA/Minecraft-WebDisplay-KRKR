/*
 * Copyright (C) 2019 BARBOTIN Nicolas
 */

// Recovered for KrkrCraft from the installed WebDisplays REMASTER 2.1.0 (MIT).
package net.montoyo.wd.block;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition.Builder;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.montoyo.wd.core.DefaultPeripheral;
import net.montoyo.wd.entity.KeyboardBlockEntity;
import net.montoyo.wd.item.ItemLinker;
import net.montoyo.wd.net.WDNetworkRegistry;
import net.montoyo.wd.net.client_bound.S2CMessageCloseGui;
import org.jetbrains.annotations.NotNull;

public class KeyboardBlockLeft extends PeripheralBlock {
    public static final EnumProperty<DefaultPeripheral> TYPE = EnumProperty.create("type", DefaultPeripheral.class);
    public static final DirectionProperty FACING = BlockStateProperties.HORIZONTAL_FACING;
    public static final VoxelShape[] KEYBOARD_AABBS = new VoxelShape[]{
        Shapes.box(0.0, 0.0, 0.1875, 1.0, 0.0625, 1.0),
        Shapes.box(0.0, 0.0, 0.0, 1.0, 0.0625, 0.8125),
        Shapes.box(0.1875, 0.0, 0.0, 1.0, 0.0625, 1.0),
        Shapes.box(0.0, 0.0, 0.0, 0.8125, 0.0625, 1.0)
    };
    private static final Property<?>[] PROPERTIES = new Property[]{TYPE, FACING};

    public KeyboardBlockLeft() {
        super(DefaultPeripheral.KEYBOARD);
        this.registerDefaultState(
            (BlockState)((BlockState)((BlockState)this.stateDefinition.any()).setValue(TYPE, DefaultPeripheral.KEYBOARD)).setValue(FACING, Direction.NORTH)
        );
    }

    public static KeyboardBlockEntity getTileEntity(BlockState state, Level world, BlockPos pos) {
        if (state.getBlock() instanceof KeyboardBlockRight) {
            Direction facing = state.getValue(FACING);
            pos = pos.relative(facing.getCounterClockWise());
            if (!world.hasChunkAt(pos)) return null;
            state = world.getBlockState(pos);
            if (!(state.getBlock() instanceof KeyboardBlockLeft) || state.getValue(FACING) != facing) return null;
        }
        if (!(state.getBlock() instanceof KeyboardBlockLeft)) return null;
        return world.getBlockEntity(pos) instanceof KeyboardBlockEntity keyboard && !keyboard.isRemoved() ? keyboard : null;
    }

    public static Direction mapDirection(Direction facing) {
        return switch (facing) {
            case NORTH -> Direction.EAST;
            case EAST -> Direction.SOUTH;
            case SOUTH -> Direction.WEST;
            case WEST -> Direction.NORTH;
            default -> facing;
        };
    }

    protected void createBlockStateDefinition(Builder<Block, BlockState> builder) {
        builder.add(PROPERTIES);
    }

    public void entityInside(BlockState state, Level world, BlockPos pos, Entity entity) {
        double rpos = (entity.getY() - (double)pos.getY()) * 16.0;
        if (!world.isClientSide && rpos >= 1.0 && rpos <= 2.0 && Math.random() < 0.25) {
            KeyboardBlockEntity tek = getTileEntity(state, world, pos);
            if (tek != null) {
                tek.simulateCat(entity);
            }
        }
    }

    @NotNull
    @Override
    protected ItemInteractionResult useItemOn(
        ItemStack stack, BlockState state, Level level, BlockPos pos, Player player, InteractionHand hand, BlockHitResult hit
    ) {
        if (stack.getItem() instanceof ItemLinker) {
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        } else {
            KeyboardBlockEntity tek = getTileEntity(state, level, pos);
            return tek != null
                ? ItemInteractionResult.sidedSuccess(tek.onRightClick(player, hand).consumesAction())
                : ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return KEYBOARD_AABBS[((Direction)state.getValue(FACING)).ordinal() - 2];
    }

    public VoxelShape getOcclusionShape(BlockState arg, BlockGetter arg2, BlockPos arg3) {
        return Shapes.empty();
    }

    private static void removeRightPiece(BlockState state, Level world, BlockPos pos) {
        BlockPos relative = pos.relative(mapDirection((Direction)state.getValue(FACING)));
        BlockState ns = world.getBlockState(relative);
        if (ns.getBlock() instanceof KeyboardBlockRight && ns.getValue(FACING) == state.getValue(FACING)) {
            world.setBlock(relative, Blocks.AIR.defaultBlockState(), 3);
        }
    }

    public static void remove(BlockState state, Level world, BlockPos pos, boolean setState, boolean drop) {
        removeRightPiece(state, world, pos);
        if (setState) {
            world.setBlock(pos, Blocks.AIR.defaultBlockState(), 3);
        }

        WDNetworkRegistry.sendToNear(world, pos, 64.0, new S2CMessageCloseGui(pos));
    }

    @Override
    public BlockState rotate(BlockState state, net.minecraft.world.level.block.Rotation rotation) {
        return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
    }

    public void onRemove(BlockState oldState, Level world, BlockPos pos, BlockState newState, boolean moved) {
        if (!world.isClientSide && !oldState.is(newState.getBlock())) {
            remove(oldState, world, pos, false, false);
        }

        super.onRemove(oldState, world, pos, newState, moved);
    }
}
