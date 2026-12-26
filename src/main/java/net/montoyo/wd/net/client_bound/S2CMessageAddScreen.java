/*
 * Copyright (C) 2018 BARBOTIN Nicolas
 */

package net.montoyo.wd.net.client_bound;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.montoyo.wd.block.ScreenBlock;
import net.montoyo.wd.entity.ScreenData;
import net.montoyo.wd.entity.ScreenBlockEntity;
import net.montoyo.wd.net.Packet;
import net.montoyo.wd.utilities.*;
import net.montoyo.wd.utilities.math.Vector2i;
import net.montoyo.wd.utilities.math.Vector3i;
import net.montoyo.wd.utilities.data.BlockSide;
import net.montoyo.wd.utilities.data.Rotation;
import net.montoyo.wd.utilities.serialization.NameUUIDPair;

import java.util.ArrayList;


public class S2CMessageAddScreen extends Packet {
    public static final CustomPacketPayload.Type<S2CMessageAddScreen> TYPE =
            new CustomPacketPayload.Type<>(id("add_screen"));

    public static final StreamCodec<FriendlyByteBuf, S2CMessageAddScreen> STREAM_CODEC =
            StreamCodec.of(
                    (buf, msg) -> msg.write(buf),
                    S2CMessageAddScreen::new
            );

    private boolean clear;
    private Vector3i pos;
    private ScreenData[] screens;

    public S2CMessageAddScreen(ScreenBlockEntity tes) {
        clear = true;
        pos = new Vector3i(tes.getBlockPos());
        screens = new ScreenData[tes.screenCount()];

        for (int i = 0; i < tes.screenCount(); i++)
            screens[i] = tes.getScreen(i);
    }

    public S2CMessageAddScreen(ScreenBlockEntity tes, ScreenData... toSend) {
        clear = false;
        pos = new Vector3i(tes.getBlockPos());
        screens = toSend;
    }

    public S2CMessageAddScreen(boolean clear, Vector3i pos, ScreenData[] screens) {
        this.clear = clear;
        this.pos = pos;
        this.screens = screens;
    }

    public S2CMessageAddScreen(FriendlyByteBuf buf) {
        super(buf);

        clear = buf.readBoolean();
        pos = new Vector3i(buf);

        int cnt = buf.readByte() & 7;

        screens = new ScreenData[cnt];
        for (int i = 0; i < cnt; i++) {
            screens[i] = new ScreenData();
            screens[i].side = BlockSide.values()[buf.readByte()];
            screens[i].size = new Vector2i(buf);
            screens[i].url = buf.readUtf();
            screens[i].resolution = new Vector2i(buf);
            screens[i].rotation = Rotation.values()[buf.readByte() & 3];
            screens[i].owner = new NameUUIDPair(buf);
            screens[i].userSyncEnabled = buf.readBoolean();
            screens[i].upgrades = new ArrayList<>();

            int numUpgrades = buf.readByte();
            for (int j = 0; j < numUpgrades; j++)
                screens[i].upgrades.add(net.montoyo.wd.utilities.serialization.Util.readItemStack(buf));
        }
    }

    @Override
    public void write(FriendlyByteBuf buf) {
        buf.writeBoolean(clear);
        pos.writeTo(buf);
        buf.writeByte(screens.length);

        for (ScreenData scr : screens) {
            buf.writeByte(scr.side.ordinal());
            scr.size.writeTo(buf);
            buf.writeUtf(scr.url);
            scr.resolution.writeTo(buf);
            buf.writeByte(scr.rotation.ordinal());
            // Keep the original packet shape even for old screens without an owner record.
            NameUUIDPair owner = scr.owner;
            if (owner == null || owner.uuid == null || owner.name == null) owner = new NameUUIDPair();
            owner.writeTo(buf);
            buf.writeBoolean(scr.userSyncEnabled);
            buf.writeByte(scr.upgrades.size());

            for (ItemStack is : scr.upgrades)
                net.montoyo.wd.utilities.serialization.Util.writeItemStack(buf, is);
        }
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    // Invoked on the client main thread only. The block update can arrive a few ticks
    // after add_screen. Never set a screen property on air or a replacement block.
    private record Deferred(Level level, S2CMessageAddScreen packet, int ticksLeft) {}
    private static final java.util.ArrayDeque<Deferred> pending = new java.util.ArrayDeque<>();

    public static void tickPending(Level level) {
        for (int n = pending.size(); n > 0; n--) {
            Deferred next = pending.removeFirst();
            if (level != next.level()) continue;
            if (next.packet().apply(level)) continue;
            if (next.ticksLeft() > 1) pending.addLast(new Deferred(level, next.packet(), next.ticksLeft() - 1));
            else Log.warning("Screen anchor at %s unavailable after synchronization", next.packet().pos);
        }
    }

    public static void discardPending(Level level, net.minecraft.core.BlockPos origin) {
        pending.removeIf(p -> (level == null || p.level() == level) && (origin == null || p.packet().pos.toBlock().equals(origin)));
    }

    @Override
    public void handle(IPayloadContext ctx) {
        if (!isClient(ctx)) return;
        ctx.enqueueWork(() -> {
            Level level = ctx.player().level();
            if (clear) discardPending(level, pos.toBlock());
            if (!apply(level)) {
                if (pending.size() >= 128) pending.removeFirst();
                pending.addLast(new Deferred(level, this, 60));
            }
        });
    }

    private boolean apply(Level level) {
        var origin = pos.toBlock();
        if (!level.hasChunkAt(origin)) return false;
        var state = level.getBlockState(origin);
        if (!(state.getBlock() instanceof ScreenBlock) || !state.getValue(ScreenBlock.hasTE)
                || !(level.getBlockEntity(origin) instanceof ScreenBlockEntity tes) || tes.isRemoved()) return false;
        if (clear) tes.clear();
        for (ScreenData entry : screens) {
            ScreenData existing = tes.getScreen(entry.side);
            // Incremental resends repair missing faces. Opening settings must leave a live
            // page, video or Gal VM alone, including its local navigation and save state.
            if (existing != null) {
                if (existing.size.x == entry.size.x && existing.size.y == entry.size.y) continue;
                tes.disableScreen(entry.side);
            }
            // Local connections may pass the payload object directly between threads.
            ScreenData scr = tes.addScreen(entry.side, new Vector2i(entry.size.x, entry.size.y),
                    new Vector2i(entry.resolution.x, entry.resolution.y), null, false);
            scr.rotation = entry.rotation;
            // URL normalization on this side is identity. Keep the same browser-side policy.
            scr.url = entry.url;
            scr.owner = entry.owner;
            scr.userSyncEnabled = entry.userSyncEnabled;
            scr.resetSyncState();
            for (ItemStack stack : entry.upgrades) scr.upgrades.add(stack.copy());
        }
        return true;
    }
}
