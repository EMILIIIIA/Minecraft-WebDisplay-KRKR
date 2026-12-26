// Recovered for KrkrCraft from the installed WebDisplays REMASTER 2.1.0 (MIT).
package net.montoyo.wd.controls.builtin;

import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.montoyo.wd.WebDisplays;
import net.montoyo.wd.controls.ScreenControl;
import net.montoyo.wd.core.MissingPermissionException;
import net.montoyo.wd.entity.ScreenBlockEntity;
import net.montoyo.wd.utilities.data.BlockSide;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.neoforge.network.handling.IPayloadContext;

public class TurnOffControl extends ScreenControl {
    public static final ResourceLocation id = ResourceLocation.parse("webdisplays:deactivate");
    public static final TurnOffControl INSTANCE = new TurnOffControl();

    public TurnOffControl() {
        super(id);
    }

    @Override
    public void write(FriendlyByteBuf buf) {
    }

    @Override
    public void handleServer(BlockPos pos, BlockSide side, ScreenBlockEntity tes, IPayloadContext ctx, Function<Integer, Boolean> permissionChecker) throws MissingPermissionException {
        this.checkPerms(2, permissionChecker, (ServerPlayer)ctx.player());
        System.out.println("Force Sync requested by " + ctx.player().getName().getString());
    }

    @OnlyIn(Dist.CLIENT)
    @Override
    public void handleClient(BlockPos pos, BlockSide side, ScreenBlockEntity tes, IPayloadContext ctx) {
        if (side != null) {
            WebDisplays.PROXY.closeGui(pos, side);
            tes.disableScreen(side);
        } else {
            for (BlockSide value : BlockSide.values()) {
                WebDisplays.PROXY.closeGui(pos, value);
                tes.disableScreen(value);
            }
        }
    }
}
