// Recovered for KrkrCraft from the installed WebDisplays REMASTER 2.1.0 (MIT).
package net.montoyo.wd.controls.builtin;

import net.montoyo.wd.compat.ScreenSpace;

import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.montoyo.wd.controls.ScreenControl;
import net.montoyo.wd.core.MissingPermissionException;
import net.montoyo.wd.entity.ScreenBlockEntity;
import net.montoyo.wd.utilities.data.BlockSide;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.neoforge.network.handling.IPayloadContext;

public class SyncConfigControl extends ScreenControl {
    public static final ResourceLocation id = ResourceLocation.parse("webdisplays:sync_config");
    private boolean enabled;

    public SyncConfigControl() {
        super(id);
    }

    public SyncConfigControl(boolean enabled) {
        super(id);
        this.enabled = enabled;
    }

    public SyncConfigControl(FriendlyByteBuf buf) {
        super(id);
        this.enabled = buf.readBoolean();
    }

    @Override
    public void write(FriendlyByteBuf buf) {
        buf.writeBoolean(this.enabled);
    }

    @Override
    public void handleServer(BlockPos pos, BlockSide side, ScreenBlockEntity tes, IPayloadContext ctx, Function<Integer, Boolean> permissionChecker) throws MissingPermissionException {
        if (tes.getScreen(side) == null || !ScreenSpace.near(ctx.player(), pos, 64.0)) return;
        this.checkPerms(net.montoyo.wd.core.ScreenRights.MODIFY_SCREEN, permissionChecker, (ServerPlayer)ctx.player());
        tes.setSyncEnabled(side, this.enabled);
    }

    @OnlyIn(Dist.CLIENT)
    @Override
    public void handleClient(BlockPos pos, BlockSide side, ScreenBlockEntity tes, IPayloadContext ctx) {
        if (tes.getScreen(side) == null) return;
        tes.setSyncEnabled(side, enabled);
        ((net.montoyo.wd.client.ClientProxy)net.montoyo.wd.WebDisplays.PROXY).screenUpdateSyncEnabledInGui(
                new net.montoyo.wd.utilities.math.Vector3i(pos), side, enabled);
    }
}
