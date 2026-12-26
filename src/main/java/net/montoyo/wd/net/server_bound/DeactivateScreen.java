package net.montoyo.wd.net.server_bound;

import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.montoyo.wd.block.ScreenBlock;
import net.montoyo.wd.compat.ScreenSpace;
import net.montoyo.wd.config.CommonConfig;
import net.montoyo.wd.entity.ScreenBlockEntity;
import net.montoyo.wd.entity.ScreenData;
import net.montoyo.wd.utilities.Multiblock;
import net.montoyo.wd.utilities.data.BlockSide;
import net.montoyo.wd.utilities.math.Vector3i;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import java.util.ArrayList;
import java.util.LinkedHashSet;

/** The dimensions are a stale-dialog check. Only the server's saved face defines the footprint. */
public record DeactivateScreen(BlockPos pos, BlockSide side, int width, int height) implements CustomPacketPayload {
    public static final Type<DeactivateScreen> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath("webdisplays", "deactivate_screen"));
    public static final StreamCodec<FriendlyByteBuf, DeactivateScreen> CODEC = StreamCodec.of((buf, request) -> {
        buf.writeBlockPos(request.pos);
        buf.writeEnum(request.side);
        buf.writeVarInt(request.width);
        buf.writeVarInt(request.height);
    }, buf -> new DeactivateScreen(buf.readBlockPos(), buf.readEnum(BlockSide.class), buf.readVarInt(), buf.readVarInt()));

    @Override public Type<DeactivateScreen> type() { return TYPE; }

    public static void handle(DeactivateScreen request, IPayloadContext ctx) {
        if (ctx.player() instanceof ServerPlayer player && !request.deactivate(player))
            player.displayClientMessage(Component.translatable("webdisplays.gui.screencfg.deactivate.denied"), false);
    }

    private static boolean authorized(ServerPlayer player, ScreenData face) {
        return player.hasPermissions(2) || (face.owner != null && player.getUUID().equals(face.owner.uuid));
    }

    boolean deactivate(ServerPlayer player) {
        var level = player.serverLevel();
        if (!player.mayBuild() || player.isSpectator() || !level.hasChunkAt(pos)
                || !(level.getBlockEntity(pos) instanceof ScreenBlockEntity anchor) || anchor.isRemoved()) return false;
        var face = anchor.getScreen(side);
        if (face == null || !authorized(player, face) || width != face.size.x || height != face.size.y
                || width < 1 || height < 1 || width > CommonConfig.Screen.maxScreenSizeX
                || height > CommonConfig.Screen.maxScreenSizeY) return false;

        var tiles = new ArrayList<BlockPos>();
        var panels = new LinkedHashSet<ScreenBlockEntity>();
        boolean inReach = false;
        double reach = player.blockInteractionRange() + 2;
        for (int y = 0; y < face.size.y; y++) {
            for (int x = 0; x < face.size.x; x++) {
                BlockPos tile = new Vector3i(pos).addMul(side.right, x).addMul(side.up, y).toBlock();
                if (!level.hasChunkAt(tile) || !level.getWorldBorder().isWithinBounds(tile)
                        || !level.mayInteract(player, tile) || !(level.getBlockState(tile).getBlock() instanceof ScreenBlock))
                    return false;
                inReach |= ScreenSpace.near(player, tile, reach);
                tiles.add(tile);
                if (level.getBlockEntity(tile) instanceof ScreenBlockEntity panel) {
                    // A second owner may have activated the reverse side at another corner.
                    for (int i = 0; i < panel.screenCount(); i++)
                        if (!authorized(player, panel.getScreen(i))) return false;
                    panels.add(panel);
                }
            }
        }
        if (!inReach || Multiblock.check(level, new Vector3i(pos), face.size, side) != null) return false;
        // Let land protection veto any tile before closing a browser, dropping upgrades or editing blocks.
        for (BlockPos tile : tiles)
            if (NeoForge.EVENT_BUS.post(new BlockEvent.BreakEvent(level, tile, level.getBlockState(tile), player)).isCanceled())
                return false;

        // Preserve every tile. Only the active anchors have block entities, and a
        // redstone upgrade may also have set the emitting flag on an ordinary tile.
        for (var panel : panels) {
            panel.onDestroy(player);
            level.removeBlockEntity(panel.getBlockPos());
        }
        for (BlockPos tile : tiles) {
            var state = level.getBlockState(tile);
            if (state.getBlock() instanceof ScreenBlock block && state != block.defaultBlockState())
                level.setBlockAndUpdate(tile, block.defaultBlockState());
        }
        return true;
    }
}
