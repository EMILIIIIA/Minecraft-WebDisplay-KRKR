/*
 * Copyright (C) 2018 BARBOTIN Nicolas
 */

// Recovered for KrkrCraft from the installed WebDisplays REMASTER 2.1.0 (MIT).
package net.montoyo.wd.net.server_bound;

import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload.Type;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.montoyo.wd.controls.ScreenControl;
import net.montoyo.wd.controls.ScreenControlRegistry;
import net.montoyo.wd.controls.builtin.AutoVolumeControl;
import net.montoyo.wd.controls.builtin.ForceSyncControl;
import net.montoyo.wd.controls.builtin.KeyTypedControl;
import net.montoyo.wd.controls.builtin.LaserControl;
import net.montoyo.wd.controls.builtin.ManageRightsAndUpdgradesControl;
import net.montoyo.wd.controls.builtin.ModifyFriendListControl;
import net.montoyo.wd.controls.builtin.ScreenModifyControl;
import net.montoyo.wd.controls.builtin.SetURLControl;
import net.montoyo.wd.controls.builtin.SyncConfigControl;
import net.montoyo.wd.controls.builtin.VideoSyncControl;
import net.montoyo.wd.core.MissingPermissionException;
import net.montoyo.wd.entity.ScreenData;
import net.montoyo.wd.utilities.Log;
import net.montoyo.wd.entity.ScreenBlockEntity;
import net.montoyo.wd.net.BufferUtils;
import net.montoyo.wd.net.Packet;
import net.montoyo.wd.utilities.data.BlockSide;
import net.montoyo.wd.utilities.data.Rotation;
import net.montoyo.wd.utilities.math.Vector2i;
import net.montoyo.wd.utilities.math.Vector3i;
import net.montoyo.wd.utilities.serialization.NameUUIDPair;
import net.neoforged.neoforge.network.handling.IPayloadContext;

public class C2SMessageScreenCtrl extends Packet {
    public static final Type<C2SMessageScreenCtrl> TYPE = new Type(id("screen_ctrl"));
    public static final StreamCodec<FriendlyByteBuf, C2SMessageScreenCtrl> STREAM_CODEC = StreamCodec.of(
        (buf, msg) -> msg.write(buf), C2SMessageScreenCtrl::new
    );
    ScreenControl control;
    BlockPos pos;
    BlockSide side;

    public C2SMessageScreenCtrl() {
    }

    public C2SMessageScreenCtrl(ScreenBlockEntity screen, BlockSide side, ScreenControl control) {
        this.pos = screen.getBlockPos();
        this.side = side;
        this.control = control;
    }

    protected static C2SMessageScreenCtrl base(ScreenBlockEntity screen, BlockSide side) {
        C2SMessageScreenCtrl packet = new C2SMessageScreenCtrl();
        packet.pos = screen.getBlockPos();
        packet.side = side;
        return packet;
    }

    public static C2SMessageScreenCtrl setURL(ScreenBlockEntity tes, BlockSide side, String url, Vector3i remoteLocation) {
        C2SMessageScreenCtrl ret = base(tes, side);
        ret.control = new SetURLControl(url, remoteLocation);
        return ret;
    }

    public C2SMessageScreenCtrl(ScreenBlockEntity tes, BlockSide side, NameUUIDPair friend, boolean del) {
        this(tes, side, new ModifyFriendListControl(friend, !del));
    }

    public C2SMessageScreenCtrl(ScreenBlockEntity tes, BlockSide side, int fr, int or) {
        this(tes, side, new ManageRightsAndUpdgradesControl(fr, or));
    }

    public C2SMessageScreenCtrl(ScreenBlockEntity tes, BlockSide side, ItemStack toRem) {
        this(tes, side, new ManageRightsAndUpdgradesControl(false, toRem));
    }

    public C2SMessageScreenCtrl(ScreenBlockEntity tes, BlockSide side, Rotation rot) {
        this(tes, side, new ScreenModifyControl(rot));
    }

    public static C2SMessageScreenCtrl resolution(ScreenBlockEntity tes, BlockSide side, Vector2i vec) {
        C2SMessageScreenCtrl ret = base(tes, side);
        ret.control = new ScreenModifyControl(vec);
        return ret;
    }

    public static C2SMessageScreenCtrl type(ScreenBlockEntity tes, BlockSide side, String text, BlockPos soundPos) {
        C2SMessageScreenCtrl ret = base(tes, side);
        ret.control = new KeyTypedControl(text, soundPos);
        return ret;
    }

    public static C2SMessageScreenCtrl laserMove(ScreenBlockEntity tes, BlockSide side, Vector2i vec) {
        C2SMessageScreenCtrl ret = base(tes, side);
        ret.control = new LaserControl(LaserControl.ControlType.MOVE, vec);
        return ret;
    }

    public static C2SMessageScreenCtrl laserDown(ScreenBlockEntity tes, BlockSide side, Vector2i vec, int button) {
        C2SMessageScreenCtrl ret = base(tes, side);
        ret.control = new LaserControl(LaserControl.ControlType.DOWN, vec, button);
        return ret;
    }

    public static C2SMessageScreenCtrl laserUp(ScreenBlockEntity tes, BlockSide side, int button) {
        C2SMessageScreenCtrl ret = base(tes, side);
        ret.control = new LaserControl(LaserControl.ControlType.UP, null, button);
        return ret;
    }

    public static C2SMessageScreenCtrl autoVol(ScreenBlockEntity tes, BlockSide side, boolean av) {
        C2SMessageScreenCtrl ret = base(tes, side);
        ret.control = new AutoVolumeControl(av);
        return ret;
    }

    public static C2SMessageScreenCtrl syncEnabled(ScreenBlockEntity tes, BlockSide side, boolean enabled) {
        C2SMessageScreenCtrl ret = base(tes, side);
        ret.control = new SyncConfigControl(enabled);
        return ret;
    }

    public static C2SMessageScreenCtrl videoSync(ScreenBlockEntity tes, BlockSide side, String key,
                                                  double seconds, boolean paused, float rate, boolean force) {
        C2SMessageScreenCtrl ret = base(tes, side);
        ret.control = force ? new ForceSyncControl(key, seconds, paused, rate)
                            : new VideoSyncControl(key, seconds, paused, rate);
        return ret;
    }

    public C2SMessageScreenCtrl(FriendlyByteBuf buf) {
        super(buf);
        this.pos = buf.readBlockPos();
        this.side = (BlockSide)BufferUtils.readEnum(buf, i -> BlockSide.values()[i], (byte)1);
        this.control = ScreenControlRegistry.parse(buf);
    }

    @Override
    public void write(FriendlyByteBuf buf) {
        buf.writeBlockPos(this.pos);
        BufferUtils.writeEnum(buf, this.side, (byte)1);
        if (this.control != null) {
            buf.writeUtf(this.control.getId().toString());
            this.control.write(buf);
        } else {
            throw new RuntimeException("ScreenControl is null!");
        }
    }

    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public void checkPermission(ServerPlayer sender, ScreenBlockEntity scr, int right) throws MissingPermissionException {
        if (!hasRight(sender, scr.getScreen(side), right)) throw new MissingPermissionException(right, sender);
    }

    private static boolean hasRight(ServerPlayer sender, ScreenData face, int right) {
        return face != null && (face.rightsFor(sender) & right) != 0;
    }

    @Override
    public void handle(IPayloadContext ctx) {
        if (!isServer(ctx) || control == null || side == null) return;
        ctx.enqueueWork(() -> {
            try {
                ServerPlayer sender = getSender(ctx);
                if (sender == null) return;

                Level level = sender.level();
                if (!level.hasChunkAt(pos) || !(level.getBlockEntity(pos) instanceof ScreenBlockEntity screen)
                    || screen.isRemoved()) return;
                ScreenData face = screen.getScreen(side);
                if (face == null) {
                    Log.debug("Ignored %s for removed face at %s on %s", control.getId(), pos, side);
                    return;
                }
                control.handleServer(pos, side, screen, ctx, right -> hasRight(sender, face, right));
            } catch (MissingPermissionException denied) {
                Log.debug("Denied %s at %s on %s", control.getId(), pos, side);
            } catch (RuntimeException failure) {
                Log.warningEx("Screen control %s failed at %s on %s", failure, control.getId(), pos, side);
            }
        });
    }
}
