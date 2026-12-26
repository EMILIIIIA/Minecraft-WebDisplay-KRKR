// WebDisplays REMASTER, KrkrCraft video synchronization (MIT).
package net.montoyo.wd.controls.builtin;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;

public final class ForceSyncControl extends VideoSyncControl {
    public static final ResourceLocation id = ResourceLocation.parse("webdisplays:force_sync");
    public ForceSyncControl(FriendlyByteBuf buf) { super(id, buf, true); }
    public ForceSyncControl(String key, double seconds, boolean paused, float speed) {
        super(id, key, seconds, paused, speed, null, true);
    }
}
