/*
 * Copyright (C) 2018 BARBOTIN Nicolas
 */

package net.montoyo.wd.block;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.phys.BlockHitResult;
import com.mojang.serialization.MapCodec;
import java.util.function.BiConsumer;
import org.jetbrains.annotations.NotNull;
import net.montoyo.wd.WebDisplays;
import net.montoyo.wd.config.CommonConfig;
import net.montoyo.wd.core.DefaultUpgrade;
import net.montoyo.wd.core.IUpgrade;
import net.montoyo.wd.core.ScreenRights;
import net.montoyo.wd.data.ScreenConfigData;
import net.montoyo.wd.entity.ScreenData;
import net.montoyo.wd.entity.ScreenBlockEntity;
import net.montoyo.wd.item.ItemLaserPointer;
import net.montoyo.wd.utilities.*;
import net.montoyo.wd.utilities.math.Vector2i;
import net.montoyo.wd.utilities.math.Vector3f;
import net.montoyo.wd.utilities.math.Vector3i;
import net.montoyo.wd.utilities.data.BlockSide;
import net.montoyo.wd.utilities.serialization.Util;

public class ScreenBlock extends BaseEntityBlock {
    public static final MapCodec<ScreenBlock> CODEC = simpleCodec(ScreenBlock::new);
    public static final BooleanProperty hasTE = BooleanProperty.create("haste");
    public static final BooleanProperty emitting = BooleanProperty.create("emitting");
    private static final Property<?>[] properties = new Property<?>[]{hasTE, emitting};

    @Override
    protected MapCodec<? extends BaseEntityBlock> codec() {
        return CODEC;
    }

    public ScreenBlock(Properties properties) {
        super(properties.strength(1.5f, 10.f));
        this.registerDefaultState(this.defaultBlockState().setValue(hasTE, false).setValue(emitting, false));
    }

    @Override
    public void onRemove(BlockState state, Level level, BlockPos pos, BlockState next, boolean moving) {
        if (next.is(this)) return;
        // /setblock and world editing bypass player mining. Only retire faces that
        // actually covered this tile. The superclass removes the replaced anchor.
        if (!level.isClientSide && !moving) {
            for (BlockSide side : BlockSide.values()) {
                var panel = ScreenProtection.anchor(level, pos, side);
                if (panel != null && !panel.getBlockPos().equals(pos))
                    panel.removeScreen(side);
            }
        }
        super.onRemove(state, level, pos, next, moving);
    }

    @Override
    protected ItemInteractionResult useItemOn(ItemStack heldItemStack, BlockState state, Level world, BlockPos position, Player player, InteractionHand hand, BlockHitResult hit) {
        boolean sneaking = player.isShiftKeyDown();
        boolean laser = heldItemStack.getItem() instanceof ItemLaserPointer;
        boolean upgrade = heldItemStack.getItem() instanceof IUpgrade;
        if ((!upgrade && hand == InteractionHand.OFF_HAND)
                || (!heldItemStack.isEmpty() && !upgrade && !(laser && sneaking)))
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;

        if (world.isClientSide)
            return sneaking ? ItemInteractionResult.SUCCESS : ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;

        ItemStack heldItem = heldItemStack;
        Vector3i pos = new Vector3i(position);

        BlockSide side = BlockSide.values()[hit.getDirection().ordinal()];

        Multiblock.findOrigin(world, pos, side, null);
        ScreenBlockEntity te = world.getBlockEntity(pos.toBlock()) instanceof ScreenBlockEntity screen ? screen : null;

        if (te != null && te.getScreen(side) != null) {
            ScreenData scr = te.getScreen(side);

            if (sneaking) {
                if (scr.rightsFor(player) == ScreenRights.NONE && !player.hasPermissions(2))
                    Util.toast(player, "restrictions");
                else if (player instanceof ServerPlayer serverPlayer) {
                    if ((scr.rightsFor(player) & ScreenRights.CHANGE_URL) != 0) te.repairSize(scr);
                    te.sendFaceTo(serverPlayer, scr);
                    new ScreenConfigData(pos, side, scr).sendTo(serverPlayer);
                }
                return ItemInteractionResult.SUCCESS;
            } else if (upgrade) {
                if (!te.hasUpgrade(side, heldItem)) {
                    if ((scr.rightsFor(player) & ScreenRights.MANAGE_UPGRADES) == 0) {
                        Util.toast(player, "restrictions");
                        return ItemInteractionResult.CONSUME;
                    }

                    if (te.addUpgrade(side, heldItem, player, false)) {
                        if (!player.isCreative())
                            heldItem.shrink(1);

                        Util.toast(player, ChatFormatting.AQUA, "upgradeOk");
                        if (player instanceof ServerPlayer)
                            WebDisplays.CRITERION_UPGRADE_SCREEN.get().trigger((ServerPlayer) player);
                    } else
                        Util.toast(player, "upgradeError");

                    return ItemInteractionResult.CONSUME;
                }
            } else {
                if ((scr.rightsFor(player) & ScreenRights.INTERACT) == 0) {
                    Util.toast(player, "restrictions");
                    return ItemInteractionResult.CONSUME;
                }

                Vector2i tmp = new Vector2i();

                float hitX = (float) (hit.getLocation().x - te.getBlockPos().getX());
                float hitY = (float) (hit.getLocation().y - te.getBlockPos().getY());
                float hitZ = (float) (hit.getLocation().z - te.getBlockPos().getZ());

                if (hit2pixels(side, hit.getBlockPos(), new Vector3i(hit.getBlockPos()), scr, hitX, hitY, hitZ, tmp))
                    if (!(player instanceof net.minecraft.server.level.ServerPlayer sp
                            && net.montoyo.wd.gal.GalServer.click(te,side,sp,tmp.x,tmp.y)))
                        te.click(side, tmp);
                return ItemInteractionResult.CONSUME;
            }
        }

        Vector2i size = Multiblock.measure(world, pos, side);
        if (size.x < 2 && size.y < 2) {
            Util.toast(player, "tooSmall");
            return ItemInteractionResult.SUCCESS;
        }

        if (size.x > CommonConfig.Screen.maxScreenSizeX || size.y > CommonConfig.Screen.maxScreenSizeY) {
            Util.toast(player, "tooBig", CommonConfig.Screen.maxScreenSizeX, CommonConfig.Screen.maxScreenSizeY);
            return ItemInteractionResult.SUCCESS;
        }

        Vector3i err = Multiblock.check(world, pos, size, side);
        if (err != null) {
            Util.toast(player, "invalid", err.toString());
            return ItemInteractionResult.SUCCESS;
        }

        BlockPos origin = pos.toBlock();
        BlockState anchor = world.getBlockState(origin);
        if (!anchor.is(this)) return ItemInteractionResult.FAIL;
        if (!anchor.getValue(hasTE)) world.setBlockAndUpdate(origin, anchor.setValue(hasTE, true));
        if (!(world.getBlockEntity(origin) instanceof ScreenBlockEntity panel) || panel.isRemoved())
            return ItemInteractionResult.FAIL;

        ScreenData added = panel.addScreen(side, size, null, player, true);
        Log.info("Activated screen at %s, face %s, size %dx%d", origin, side, size.x, size.y);
        if (sneaking && player instanceof ServerPlayer serverPlayer) {
            panel.sendFaceTo(serverPlayer, added);
            new ScreenConfigData(pos, side, added).sendTo(serverPlayer);
        } else {
            player.displayClientMessage(Component.translatable("webdisplays.screen.activated", size.x, size.y), true);
        }
        return ItemInteractionResult.SUCCESS;
    }

    @Override
    public void neighborChanged(BlockState state, Level world, BlockPos pos, Block block, BlockPos source,
                                boolean isMoving) {
        if (block != this && !world.isClientSide && !state.getValue(emitting)) {
            for (BlockSide side : BlockSide.values()) {
                Vector3i vec = new Vector3i(pos);
                Multiblock.findOrigin(world, vec, side, null);

                ScreenBlockEntity tes = (ScreenBlockEntity) world.getBlockEntity(vec.toBlock());
                if (tes != null && tes.hasUpgrade(side, DefaultUpgrade.REDINPUT)) {
                    Direction facing = Direction.from2DDataValue(side.reverse().ordinal()); //Opposite face
                    vec.sub(pos.getX(), pos.getY(), pos.getZ()).neg();
//                    tes.updateJSRedstone(side, new Vector2i(vec.dot(side.right), vec.dot(side.up)), world.getSignal(pos, facing));
                }
            }
        }
    }
    
    public static boolean hit2pixels(BlockSide side, BlockPos bpos, Vector3i pos, ScreenData scr, float hitX, float hitY, float hitZ, Vector2i dst) {
        if(side.right.x < 0)
            hitX -= 1.f;

        if(side.right.z < 0 || side == BlockSide.TOP || side == BlockSide.BOTTOM)
            hitZ -= 1.f;

        Vector3f rel = new Vector3f(hitX, hitY, hitZ);

        // this dot is acting as a "get distance from plane" where the plane is the edge of the screen
        float cx = rel.dot(side.right.toFloat()) - 2.f / 16.f;
        float cy = rel.dot(side.up.toFloat()) - 2.f / 16.f;
        float sw = ((float) scr.size.x) - 4.f / 16.f;
        float sh = ((float) scr.size.y) - 4.f / 16.f;

        cx /= sw;
        cy /= sh;

        if (cx >= 0.f && cx <= 1.0 && cy >= 0.f && cy <= 1.f) {
            if (side != BlockSide.BOTTOM)
                cy = 1.f - cy;

            switch (scr.rotation) {
                case ROT_90:
                    cy = 1.0f - cy;
                    break;

                case ROT_180:
                    cx = 1.0f - cx;
                    cy = 1.0f - cy;
                    break;

                case ROT_270:
                    cx = 1.0f - cx;
                    break;
            }

            cx *= (float) scr.resolution.x;
            cy *= (float) scr.resolution.y;

            if (scr.rotation.isVertical) {
                dst.x = (int) cy;
                dst.y = (int) cx;
            } else {
                dst.x = (int) cx;
                dst.y = (int) cy;
            }

            return true;
        }

        return false;
    }

    /************************************************* DESTRUCTION HANDLING *************************************************/

    @Override
    public boolean onDestroyedByPlayer(BlockState state, Level level, BlockPos pos, Player player,
                                       boolean willHarvest, FluidState fluid) {
        return !ScreenProtection.active(level, pos)
                && super.onDestroyedByPlayer(state, level, pos, player, willHarvest, fluid);
    }

    @Override
    public boolean canEntityDestroy(BlockState state, BlockGetter level, BlockPos pos, Entity entity) {
        return (!(level instanceof Level world) || !ScreenProtection.active(world, pos))
                && super.canEntityDestroy(state, level, pos, entity);
    }

    @Override
    protected void onExplosionHit(BlockState state, Level level, BlockPos pos, Explosion explosion,
                                  BiConsumer<ItemStack, BlockPos> drops) {
        // Check before the loot table runs, so protected tiles cannot produce free drops.
        if (!ScreenProtection.active(level, pos)) super.onExplosionHit(state, level, pos, explosion, drops);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        // Extending a live rectangle used to remove all its faces in setPlacedBy.
        for (Direction direction : Direction.values())
            if (ScreenProtection.active(context.getLevel(), context.getClickedPos().relative(direction))) return null;
        return super.getStateForPlacement(context);
    }

    /************************************************* STUFF THAT'S UNLIKELY TO BE TOUCHED BUT NEEDS TO BE HERE *************************************************/

    @Override
    public @NotNull PushReaction getPistonPushReaction(BlockState state) {
        return PushReaction.IGNORE;
    }

    @Override
    public int getSignal(BlockState state, BlockGetter level, BlockPos pos, Direction direction) {
        return state.getValue(emitting) ? 15 : 0;
    }

    @Override
    public boolean isSignalSource(BlockState state) {
        return state.getValue(emitting);
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return state.getValue(hasTE) ? new ScreenBlockEntity(pos, state) : null;
    }

    @Override
    public RenderShape getRenderShape(BlockState state) {
        return RenderShape.MODEL;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(properties);
    }
}
