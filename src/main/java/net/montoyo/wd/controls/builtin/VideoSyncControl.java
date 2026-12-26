/*
 * WebDisplays REMASTER, KrkrCraft video synchronization (MIT).
 */
package net.montoyo.wd.controls.builtin;

import net.montoyo.wd.compat.ScreenSpace;

import java.util.UUID;
import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.montoyo.wd.controls.ScreenControl;
import net.montoyo.wd.core.ScreenRights;
import net.montoyo.wd.entity.ScreenBlockEntity;
import net.montoyo.wd.entity.ScreenData;
import net.montoyo.wd.utilities.data.BlockSide;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/** One host lease per face. Client samples have no owner. The server supplies the sender's UUID. */
public class VideoSyncControl extends ScreenControl {
    public static final ResourceLocation id = ResourceLocation.parse("webdisplays:video_sync");
    private final String media;
    private final double seconds;
    private final boolean paused;
    private final float speed;
    private final UUID host;
    protected final boolean forced;

    public VideoSyncControl(String media, double seconds, boolean paused, float speed) {
        this(id, media, seconds, paused, speed, null, false);
    }

    protected VideoSyncControl(ResourceLocation name, String media, double seconds, boolean paused,
                               float speed, UUID host, boolean forced) {
        super(name);
        this.media = media;
        this.seconds = seconds;
        this.paused = paused;
        this.speed = speed;
        this.host = host;
        this.forced = forced;
    }

    public VideoSyncControl(FriendlyByteBuf buf) { this(id, buf, false); }

    protected VideoSyncControl(ResourceLocation name, FriendlyByteBuf buf, boolean forced) {
        this(name, buf.readUtf(256), buf.readDouble(), buf.readBoolean(), buf.readFloat(),
                buf.readBoolean() ? buf.readUUID() : null, forced);
    }

    @Override
    public void write(FriendlyByteBuf buf) {
        buf.writeUtf(media, 256);
        buf.writeDouble(seconds);
        buf.writeBoolean(paused);
        buf.writeFloat(speed);
        buf.writeBoolean(host != null);
        if (host != null) buf.writeUUID(host);
    }

    public static long now() { return net.minecraft.Util.getMillis(); }

    public boolean valid() {
        return !media.isEmpty() && Double.isFinite(seconds) && seconds >= 0 && seconds <= 31536000
                && Float.isFinite(speed) && speed >= 0.0625F && speed <= 16F;
    }

    @Override
    public void handleServer(BlockPos pos, BlockSide side, ScreenBlockEntity tes, IPayloadContext ctx,
                             Function<Integer,Boolean> allowed) {
        if (host != null || this instanceof ForceSyncBroadcast || !valid()) return;
        if (!(ctx.player() instanceof ServerPlayer player) || !ScreenSpace.near(player, pos, 64.0)) return;
        ScreenData screen = tes.getScreen(side);
        if (screen == null || !allowed.apply(ScreenRights.INTERACT)) return;
        screen.updateSyncEnabled();
        if (!screen.userSyncEnabled || !net.montoyo.wd.config.CommonConfig.VideoSync.enabled) return;
        if (!media.equals(screen.syncMedia) && !net.montoyo.wd.utilities.VideoType.samePlatform(screen.url, media)) return;
        long clock = now();
        UUID sender = player.getUUID();
        if (!forced && screen.hasMaster(clock) && !sender.equals(screen.syncMasterUUID)) {
            var current = player.serverLevel().getPlayerByUUID(screen.syncMasterUUID);
            if (current != null && ScreenSpace.near(current, pos, 64.0)) return;
        }
        screen.updateSyncState(sender, seconds, paused, speed, clock);
        tes.broadcastToWatchers(side, forced
                ? new ForceSyncBroadcast(media, seconds, paused, speed, sender)
                : new VideoSyncControl(id, media, seconds, paused, speed, sender, false));
    }

    @Override
    @OnlyIn(Dist.CLIENT)
    public void handleClient(BlockPos pos, BlockSide side, ScreenBlockEntity tes, IPayloadContext ctx) {
        if (host == null || this instanceof ForceSyncControl || !valid()) return;
        ScreenData screen = tes.getScreen(side);
        if (screen == null || !screen.syncEnabled || screen.browser == null || !media.equals(screen.syncMedia)) return;
        long clock = now();
        boolean changed = !screen.hasMaster(clock) || !host.equals(screen.syncMasterUUID);
        boolean seek = changed || forced || Math.abs(screen.projectedTime(clock) - seconds) > 0.75;
        screen.updateSyncState(host, seconds, paused, speed, clock);
        if (!host.equals(ctx.player().getUUID())) {
            screen.needsSeek |= seek;
            screen.nextProbe = 0;
        }
        if (changed || forced)
            ((net.montoyo.wd.client.ClientProxy) net.montoyo.wd.WebDisplays.PROXY).screenUpdateSyncEnabledInGui(
                    new net.montoyo.wd.utilities.math.Vector3i(pos), side, screen.userSyncEnabled);
    }
}
