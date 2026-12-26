/*
 * Copyright (C) 2018 BARBOTIN Nicolas
 */
package net.montoyo.wd.entity;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.animal.Ocelot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.state.BlockState;
import net.montoyo.wd.WebDisplays;
import net.montoyo.wd.core.ScreenRights;
import net.montoyo.wd.data.KeyboardData;
import net.montoyo.wd.registry.TileRegistry;
import net.montoyo.wd.utilities.serialization.Util;

public class KeyboardBlockEntity extends AbstractPeripheralBlockEntity {
    private static final String RANDOM_CHARS = "AZERTYUIOPQSDFGHJKLMWXCVBNazertyuiopqsdfghjklmwxcvbn0123456789";

    public KeyboardBlockEntity(BlockPos pos, BlockState state) {
        super(TileRegistry.KEYBOARD.get(), pos, state);
    }

    private boolean available() {
        return level != null && !level.isClientSide && !isRemoved();
    }

    private ScreenData target(ScreenBlockEntity screen) {
        if (screen == null || screen.isRemoved() || screen.getLevel() != level || screenSide == null) return null;
        ScreenData data = screen.getScreen(screenSide);
        // A face may be going away, or an old save may have no OwnerName tag.
        if (data == null || data.owner == null || data.owner.uuid == null
                || data.owner.name == null || data.owner.isBlank()) return null;
        return data;
    }

    @Override
    public InteractionResult onRightClick(Player player, InteractionHand hand) {
        if (!available() || !(player instanceof ServerPlayer serverPlayer)) return InteractionResult.SUCCESS;
        if (!isScreenChunkLoaded()) {
            Util.toast(player, "chunkUnloaded");
            return InteractionResult.SUCCESS;
        }
        ScreenBlockEntity screen = getConnectedScreen();
        ScreenData data = target(screen);
        if (data == null) Util.toast(player, "notLinked");
        else if ((data.rightsFor(player) & ScreenRights.INTERACT) == 0) Util.toast(player, "restrictions");
        else new KeyboardData(screen, screenSide, getBlockPos()).sendTo(serverPlayer);
        return InteractionResult.SUCCESS;
    }

    public void simulateCat(Entity entity) {
        if (!available() || entity.isRemoved() || entity.level() != level || !isLinked() || !isScreenChunkLoaded()) return;
        // A collision must never force-load a remote chunk or unlink a transiently missing screen.
        ScreenBlockEntity screen = getConnectedScreenEx();
        ScreenData data = target(screen);
        if (data == null) return;
        int rights = entity instanceof Player player ? data.rightsFor(player) : data.otherRights;
        if ((rights & ScreenRights.INTERACT) == 0) return;
        char key = RANDOM_CHARS.charAt(level.random.nextInt(RANDOM_CHARS.length()));
        screen.type(screenSide, "t" + key, getBlockPos());
        if (entity instanceof Ocelot && level.getPlayerByUUID(data.owner.uuid) instanceof ServerPlayer owner)
            WebDisplays.CRITERION_KEYBOARD_CAT.get().trigger(owner);
    }
}
