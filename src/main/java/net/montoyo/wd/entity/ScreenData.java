// Recovered for KrkrCraft from the installed WebDisplays REMASTER 2.1.0 (MIT).
package net.montoyo.wd.entity;

import java.util.ArrayList;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup.Provider;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.montoyo.wd.WebDisplays;
import net.montoyo.wd.config.CommonConfig;
import net.montoyo.wd.utilities.Log;
import net.montoyo.wd.utilities.NibbleArray;
import net.montoyo.wd.utilities.ScreenIterator;
import net.montoyo.wd.utilities.VideoType;
import net.montoyo.wd.utilities.data.BlockSide;
import net.montoyo.wd.utilities.data.Rotation;
import net.montoyo.wd.utilities.math.Vector2i;
import net.montoyo.wd.utilities.serialization.NameUUIDPair;

public class ScreenData {
    public BlockSide side;
    public Vector2i size;
    public Vector2i resolution;
    public Rotation rotation = Rotation.ROT_0;
    public String url;
    protected VideoType videoType;
    public NameUUIDPair owner;
    public ArrayList<NameUUIDPair> friends;
    public int friendRights;
    public int otherRights;
    public ScreenBrowser browser;
    // Transient, per face. Opposite sides of a multiblock may have different dimensions.
    public boolean inViewRange;
    public ArrayList<ItemStack> upgrades;
    public boolean doTurnOnAnim;
    public long turnOnTime;
    public Player laserUser;
    public final Vector2i lastMousePos = new Vector2i();
    public NibbleArray redstoneStatus;
    public boolean autoVolume = true;
    public volatile int mouseType;
    public boolean userSyncEnabled;
    public boolean syncEnabled;
    public UUID syncMasterUUID;
    public double syncPlaybackTime;
    public boolean syncPaused;
    public float syncSpeed = 1.0f;
    public long syncUpdateTimestamp;
    public static final long MASTER_TIMEOUT_MS = 6000;
    public String syncMedia = "";
    public boolean needsSeek;
    public long forceUntil;
    public long nextProbe;
    public long pendingProbe;
    public long lastSyncSentTime;
    public double lastSentPosition;
    public float lastSentSpeed;
    public boolean lastSentPause;
    public long lastProbeAt;

    public static ScreenData deserialize(CompoundTag tag, Provider registries) {
        ScreenData ret = new ScreenData();
        ret.side = BlockSide.values()[tag.getByte("Side")];
        ret.size = new Vector2i(tag.getInt("Width"), tag.getInt("Height"));
        ret.resolution = new Vector2i(tag.getInt("ResolutionX"), tag.getInt("ResolutionY"));
        ret.rotation = Rotation.values()[tag.getByte("Rotation")];
        ret.url = tag.getString("URL");
        ret.videoType = VideoType.getTypeFromURL(ret.url);
        if (ret.resolution.x <= 0 || ret.resolution.y <= 0) {
            float psx = (float)ret.size.x * 16.0F - 4.0F;
            float psy = (float)ret.size.y * 16.0F - 4.0F;
            psx *= 8.0F;
            psy *= 8.0F;
            ret.resolution.x = (int)psx;
            ret.resolution.y = (int)psy;
        }

        if (tag.contains("OwnerName") && tag.hasUUID("OwnerUUID")) {
            String name = tag.getString("OwnerName");
            UUID uuid = tag.getUUID("OwnerUUID");
            ret.owner = new NameUUIDPair(name, uuid);
        }

        ListTag friends = tag.getList("Friends", 10);
        ret.friends = new ArrayList<>(friends.size());

        for (int i = 0; i < friends.size(); i++) {
            CompoundTag nf = friends.getCompound(i);
            NameUUIDPair pair = new NameUUIDPair(nf.getString("Name"), nf.getUUID("UUID"));
            ret.friends.add(pair);
        }

        ret.friendRights = tag.getByte("FriendRights");
        ret.otherRights = tag.getByte("OtherRights");
        ListTag upgrades = tag.getList("Upgrades", 10);
        ret.upgrades = new ArrayList<>();

        for (int i = 0; i < upgrades.size(); i++) {
            ret.upgrades.add(ItemStack.parseOptional(registries, upgrades.getCompound(i)));
        }

        if (tag.contains("AutoVolume")) {
            ret.autoVolume = tag.getBoolean("AutoVolume");
        }

        if (tag.contains("SyncEnabled")) {
            ret.userSyncEnabled = tag.getBoolean("SyncEnabled");
        }

        ret.updateSyncEnabled();
        return ret;
    }

    public CompoundTag serialize(Provider registries) {
        CompoundTag tag = new CompoundTag();
        tag.putByte("Side", (byte)this.side.ordinal());
        tag.putInt("Width", this.size.x);
        tag.putInt("Height", this.size.y);
        tag.putInt("ResolutionX", this.resolution.x);
        tag.putInt("ResolutionY", this.resolution.y);
        tag.putByte("Rotation", (byte)this.rotation.ordinal());
        tag.putString("URL", this.url);
        if (this.owner == null || this.owner.uuid == null || this.owner.name == null || this.owner.isBlank()) {
            Log.warning("Found TES with NO OWNER!!");
        } else {
            tag.putString("OwnerName", this.owner.name);
            tag.putUUID("OwnerUUID", this.owner.uuid);
        }

        ListTag list = new ListTag();

        for (NameUUIDPair f : this.friends) {
            CompoundTag nf = new CompoundTag();
            nf.putString("Name", f.name);
            nf.putUUID("UUID", f.uuid);
            list.add(nf);
        }

        tag.put("Friends", list);
        tag.putByte("FriendRights", (byte)this.friendRights);
        tag.putByte("OtherRights", (byte)this.otherRights);
        list = new ListTag();

        for (ItemStack is : this.upgrades) {
            list.add(is.save(registries));
        }

        tag.put("Upgrades", list);
        tag.putBoolean("AutoVolume", this.autoVolume);
        tag.putBoolean("SyncEnabled", this.userSyncEnabled);
        return tag;
    }

    public int rightsFor(Player ply) {
        return this.rightsFor(ply.getGameProfile().getId());
    }

    public int rightsFor(UUID uuid) {
        if (uuid == null || this.owner == null || this.owner.uuid == null || this.owner.name == null || this.owner.isBlank()) return 0;
        if (this.owner.uuid.equals(uuid)) {
            return 255;
        } else {
            return this.friends.stream().anyMatch(f -> f.uuid.equals(uuid)) ? this.friendRights : this.otherRights;
        }
    }

    public void setupRedstoneStatus(Level world, BlockPos start) {
        if (!world.isClientSide()) {
            if (this.redstoneStatus == null) {
                Direction[] VALUES = Direction.values();
                this.redstoneStatus = new NibbleArray(this.size.x * this.size.y);
                Direction facing = VALUES[this.side.reverse().ordinal()];
                ScreenIterator it = new ScreenIterator(start, this.side, this.size);

                while (it.hasNext()) {
                    int idx = it.getIndex();
                    this.redstoneStatus.set(idx, world.getSignal(it.next(), facing));
                }
            }
        }
    }

    public void clampResolution() {
        if (this.resolution.x > CommonConfig.Screen.maxResolutionX) {
            float newY = (float)this.resolution.y * (float)CommonConfig.Screen.maxResolutionX / (float)this.resolution.x;
            this.resolution.x = CommonConfig.Screen.maxResolutionX;
            this.resolution.y = (int)newY;
        }

        if (this.resolution.y > CommonConfig.Screen.maxResolutionY) {
            float newX = (float)this.resolution.x * (float)CommonConfig.Screen.maxResolutionY / (float)this.resolution.y;
            this.resolution.x = (int)newX;
            this.resolution.y = CommonConfig.Screen.maxResolutionY;
        }
    }

    public void closeBrowser() {
        var previous = browser;
        browser = null;
        mouseType = 0;
        resetSyncState();
        if (previous != null) previous.releaseView();
    }

    public void createBrowser(ScreenBlockEntity be, boolean doAnim) {
        if (this.browser != null || !be.isLoaded() || be.isRemoved() || be.getScreen(side) != this) return;
        WebDisplays.PROXY.createScreenBrowser(be, this, doAnim);
    }

    public void updateSyncEnabled() {
        var media = VideoType.identify(url);
        syncEnabled = userSyncEnabled && CommonConfig.VideoSync.enabled && media != null;
        syncMedia = media == null ? "" : media.key();
        videoType = media == null ? null : media.type();
    }

    public void resetSyncState() {
        syncMasterUUID = null;
        syncPlaybackTime = 0.0;
        syncPaused = false;
        syncSpeed = 1.0f;
        syncUpdateTimestamp = lastSyncSentTime = nextProbe = pendingProbe = forceUntil = 0;
        needsSeek = false;
        updateSyncEnabled();
    }

    public void updateSyncState(UUID master, double position, boolean paused, float speed, long now) {
        syncMasterUUID = master;
        syncPlaybackTime = position;
        syncPaused = paused;
        syncSpeed = speed;
        syncUpdateTimestamp = now;
    }

    public boolean hasMaster(long now) {
        return syncMasterUUID != null && now - syncUpdateTimestamp < MASTER_TIMEOUT_MS;
    }

    public double projectedTime(long now) {
        return syncPlaybackTime + (syncPaused ? 0.0 : Math.max(0L, now - syncUpdateTimestamp) * syncSpeed / 1000.0);
    }
}
