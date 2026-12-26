// WebDisplays REMASTER, KrkrCraft video synchronization (MIT).
package net.montoyo.wd.controls.builtin;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;

public final class ForceSyncBroadcast extends VideoSyncControl {
    public static final ResourceLocation id = ResourceLocation.parse("webdisplays:force_sync_broadcast");
    public ForceSyncBroadcast(FriendlyByteBuf buf) { super(id, buf, true); }
    public ForceSyncBroadcast(String key, double seconds, boolean paused, float speed, java.util.UUID host) {
        super(id, key, seconds, paused, speed, host, true);
    }
}
