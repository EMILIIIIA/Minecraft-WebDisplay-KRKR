// Recovered for KrkrCraft from the installed WebDisplays REMASTER 2.1.0 (MIT).
package net.montoyo.wd.controls;

import java.lang.reflect.Method;
import java.util.HashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.montoyo.wd.controls.builtin.AutoVolumeControl;
import net.montoyo.wd.controls.builtin.ClickControl;
import net.montoyo.wd.controls.builtin.ForceSyncBroadcast;
import net.montoyo.wd.controls.builtin.ForceSyncControl;
import net.montoyo.wd.controls.builtin.JSRequestControl;
import net.montoyo.wd.controls.builtin.KeyTypedControl;
import net.montoyo.wd.controls.builtin.LaserControl;
import net.montoyo.wd.controls.builtin.ManageRightsAndUpdgradesControl;
import net.montoyo.wd.controls.builtin.ModifyFriendListControl;
import net.montoyo.wd.controls.builtin.OwnerControl;
import net.montoyo.wd.controls.builtin.ScreenModifyControl;
import net.montoyo.wd.controls.builtin.SetURLControl;
import net.montoyo.wd.controls.builtin.SyncConfigControl;
import net.montoyo.wd.controls.builtin.TurnOffControl;
import net.montoyo.wd.controls.builtin.VideoSyncControl;
import net.montoyo.wd.entity.ScreenBlockEntity;
import net.montoyo.wd.utilities.Log;
import net.montoyo.wd.utilities.data.BlockSide;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.network.handling.IPayloadContext;

public class ScreenControlRegistry {
    private static final HashMap<ResourceLocation, ScreenControlType<?>> CONTROL_TYPES = new HashMap<>();

    public static void register(ResourceLocation name, ScreenControlType<?> type) {
        if (CONTROL_TYPES.containsKey(name)) {
            Log.warning("ScreenControlRegistry#CONTROL_TYPES already contains an entry with name " + name);
            throw new IllegalArgumentException("Cannot have two entries with the same name.");
        } else {
            CONTROL_TYPES.put(name, type);
            if (!FMLEnvironment.production && FMLEnvironment.dist.isClient()) {
                boolean shouldThrow = false;

                try {
                    Method m = type.clazz.getMethod("handleClient", BlockPos.class, BlockSide.class, ScreenBlockEntity.class, IPayloadContext.class);
                    OnlyIn onlyIn = m.getAnnotation(OnlyIn.class);
                    if (onlyIn == null) {
                        shouldThrow = true;
                    }

                    Dist d = onlyIn.value();
                    if (d != Dist.CLIENT) {
                        shouldThrow = true;
                    }
                } catch (Throwable var6) {
                }

                if (shouldThrow) {
                    Log.warning("handleClient on ScreenControl classes MUST be marked with `@OnlyIn(Dist.CLIENT)`, but it is not on " + type.clazz);
                    throw new IllegalStateException(
                        "handleClient on ScreenControl classes MUST be marked with `@OnlyIn(Dist.CLIENT)`, but it is not on " + type.clazz
                    );
                }
            }
        }
    }

    public static ScreenControl parse(FriendlyByteBuf buf) {
        return CONTROL_TYPES.get(ResourceLocation.parse(buf.readUtf())).deserializer.apply(buf);
    }

    public static void init() {
    }

    static {
        register(SetURLControl.id, new ScreenControlType<>(SetURLControl.class, SetURLControl::new));
        register(KeyTypedControl.id, new ScreenControlType<>(KeyTypedControl.class, KeyTypedControl::new));
        register(AutoVolumeControl.id, new ScreenControlType<>(AutoVolumeControl.class, AutoVolumeControl::new));
        register(JSRequestControl.id, new ScreenControlType<>(JSRequestControl.class, JSRequestControl::new));
        register(LaserControl.id, new ScreenControlType<>(LaserControl.class, LaserControl::new));
        register(ScreenModifyControl.id, new ScreenControlType<>(ScreenModifyControl.class, ScreenModifyControl::new));
        register(ModifyFriendListControl.id, new ScreenControlType<>(ModifyFriendListControl.class, ModifyFriendListControl::new));
        register(ManageRightsAndUpdgradesControl.id, new ScreenControlType<>(ManageRightsAndUpdgradesControl.class, ManageRightsAndUpdgradesControl::new));
        register(ClickControl.id, new ScreenControlType<>(ClickControl.class, ClickControl::new));
        register(OwnerControl.id, new ScreenControlType<>(OwnerControl.class, OwnerControl::new));
        register(TurnOffControl.id, new ScreenControlType<>(TurnOffControl.class, buf -> TurnOffControl.INSTANCE));
        register(SyncConfigControl.id, new ScreenControlType<>(SyncConfigControl.class, SyncConfigControl::new));
        register(ForceSyncControl.id, new ScreenControlType<>(ForceSyncControl.class, ForceSyncControl::new));
        register(VideoSyncControl.id, new ScreenControlType<>(VideoSyncControl.class, VideoSyncControl::new));
        register(ForceSyncBroadcast.id, new ScreenControlType<>(ForceSyncBroadcast.class, ForceSyncBroadcast::new));
    }
}
