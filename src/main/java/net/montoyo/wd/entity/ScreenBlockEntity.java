/*
 * Copyright (C) 2019 BARBOTIN Nicolas
 */

// Recovered for KrkrCraft from the installed WebDisplays REMASTER 2.1.0 (MIT).
package net.montoyo.wd.entity;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup.Provider;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.HitResult.Type;
import net.montoyo.wd.WebDisplays;
import net.montoyo.wd.block.ScreenBlock;
import net.montoyo.wd.config.CommonConfig;
import net.montoyo.wd.controls.ScreenControl;
import net.montoyo.wd.controls.builtin.ClickControl;
import net.montoyo.wd.controls.builtin.LaserControl;
import net.montoyo.wd.core.DefaultUpgrade;
import net.montoyo.wd.core.IUpgrade;
import net.montoyo.wd.data.ScreenConfigData;
import net.montoyo.wd.net.WDNetworkRegistry;
import net.montoyo.wd.net.client_bound.S2CMessageAddScreen;
import net.montoyo.wd.net.client_bound.S2CMessageScreenUpdate;
import net.montoyo.wd.registry.BlockRegistry;
import net.montoyo.wd.registry.ItemRegistry;
import net.montoyo.wd.registry.TileRegistry;
import net.montoyo.wd.utilities.Log;
import net.montoyo.wd.utilities.Multiblock;
import net.montoyo.wd.utilities.ScreenIterator;
import net.montoyo.wd.utilities.VideoType;
import net.montoyo.wd.utilities.data.BlockSide;
import net.montoyo.wd.utilities.data.Rotation;
import net.montoyo.wd.utilities.math.MutableAABB;
import net.montoyo.wd.utilities.math.Vector2i;
import net.montoyo.wd.utilities.math.Vector3f;
import net.montoyo.wd.utilities.math.Vector3i;
import net.montoyo.wd.utilities.serialization.NameUUIDPair;
import net.montoyo.wd.utilities.serialization.TypeData;

public class ScreenBlockEntity extends BlockEntity {
    private final ArrayList<ScreenData> screens = new ArrayList<>();
    private AABB renderBB = new AABB(0.0, 0.0, 0.0, 1.0, 1.0, 1.0);
    private boolean loaded = true;
    public float ytVolume = Float.POSITIVE_INFINITY;

    public ScreenBlockEntity(BlockPos arg2, BlockState arg3) {
        super((BlockEntityType)TileRegistry.SCREEN_BLOCK_ENTITY.get(), arg2, arg3);
    }

    public void forEachScreenBlocks(BlockSide side, Consumer<BlockPos> func) {
        ScreenData scr = this.getScreen(side);
        if (scr != null) {
            ScreenIterator it = new ScreenIterator(this.getBlockPos(), side, scr.size);

            while (it.hasNext()) {
                func.accept(it.next());
            }
        }
    }

    public boolean isLoaded() {
        return this.loaded;
    }

    public void load() {
        this.loaded = true;
    }

    public void unload() {
        for (ScreenData scr : this.screens) {
            scr.closeBrowser();
        }

        this.screens.clear();
        this.loaded = false;
    }

    protected void loadAdditional(CompoundTag tag, Provider registries) {
        super.loadAdditional(tag, registries);
        ListTag list = tag.getList("WDScreens", 10);
        for (ScreenData screen : this.screens) screen.closeBrowser();
        this.screens.clear();
        for (int i = 0; i < list.size(); i++)
            this.screens.add(ScreenData.deserialize(list.getCompound(i), registries));
        // Loading a chunk or a moved panel must not start playback.
        this.updateAABB();
    }

    private boolean pendingAssemblyUpdate;

    // A moved panel can appear in an already tracked chunk. Send its copied NBT with the block
    // change. Ordinary redstone/block changes must not restart a running browser.
    void finishAssembly() {
        updateAABB();
        setChanged();
        pendingAssemblyUpdate = true;
        level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), net.minecraft.world.level.block.Block.UPDATE_CLIENTS);
    }

    void moveFaceTo(ScreenBlockEntity destination, ScreenData face) {
        if (screens.remove(face)) destination.screens.add(face);
    }

    @Override
    @Nullable
    public ClientboundBlockEntityDataPacket getUpdatePacket() {
        if (!pendingAssemblyUpdate) return null;
        pendingAssemblyUpdate = false;
        return ClientboundBlockEntityDataPacket.create(this);
    }

    public CompoundTag getUpdateTag(Provider registries) {
        CompoundTag tag = new CompoundTag();
        this.saveAdditional(tag, registries);
        return tag;
    }

    public void handleUpdateTag(CompoundTag tag, Provider registries) {
        this.loadAdditional(tag, registries);
    }

    protected void saveAdditional(CompoundTag tag, Provider registries) {
        super.saveAdditional(tag, registries);
        ListTag list = new ListTag();

        for (ScreenData scr : this.screens) {
            list.add(scr.serialize(registries));
        }

        tag.put("WDScreens", list);
    }

    public ScreenData addScreen(BlockSide side, Vector2i size, @Nullable Vector2i resolution, @Nullable Player owner, boolean sendUpdate) {
        for (ScreenData scr : this.screens) {
            if (scr.side == side) {
                return scr;
            }
        }

        ScreenData ret = new ScreenData();
        ret.side = side;
        ret.size = size;
        ret.url = CommonConfig.Browser.homepage;
        ret.friends = new ArrayList<>();
        ret.friendRights = 51;
        ret.otherRights = 51;
        ret.upgrades = new ArrayList<>();
        if (owner != null) {
            ret.owner = new NameUUIDPair(owner.getGameProfile());
            if (side == BlockSide.TOP || side == BlockSide.BOTTOM) {
                int rot = (int)Math.floor((double)(owner.getYRot() * 4.0F / 360.0F) + 2.5) & 3;
                if (side == BlockSide.TOP) {
                    if (rot == 1) {
                        rot = 3;
                    } else if (rot == 3) {
                        rot = 1;
                    }
                }

                ret.rotation = Rotation.values()[rot];
            }
        }

        if (resolution != null && resolution.x >= 1 && resolution.y >= 1) {
            ret.resolution = resolution;
        } else {
            ret.resolution = defaultResolution(size);
        }

        ret.clampResolution();
        this.screens.add(ret);
        if (!this.level.isClientSide) {
            ret.setupRedstoneStatus(this.level, this.getBlockPos());
            if (sendUpdate) {
                WDNetworkRegistry.sendToNear(this.level, this.getBlockPos(), audienceRadius(), new S2CMessageAddScreen(this, ret));
            }
        }

        if (this.level.isClientSide) {
            this.updateAABB();
        } else {
            this.setChanged();
        }

        return ret;
    }

    private static Vector2i defaultResolution(Vector2i size) {
        return new Vector2i(size.x * 128 - 32, size.y * 128 - 32);
    }

    /** Old saves may contain the last activated size even after more blocks were added.
     * Check on user interaction, when the surrounding chunks are available. */
    public void repairSize(ScreenData face) {
        if (level.isClientSide || getScreen(face.side) != face || net.montoyo.wd.gal.GalServer.active(this, face.side))
            return;
        var origin = new Vector3i(worldPosition);
        var actual = Multiblock.measure(level, origin, face.side);
        if (actual.x == face.size.x && actual.y == face.size.y) return;
        if ((actual.x < 2 && actual.y < 2) || actual.x > CommonConfig.Screen.maxScreenSizeX
                || actual.y > CommonConfig.Screen.maxScreenSizeY || Multiblock.check(level, origin, actual, face.side) != null)
            return;
        var previous = defaultResolution(face.size);
        if (face.resolution.x == previous.x && face.resolution.y == previous.y) {
            face.resolution = defaultResolution(actual);
            face.clampResolution();
        }
        Log.info("Repaired screen size on %s from %dx%d to %dx%d", face.side, face.size.x, face.size.y, actual.x, actual.y);
        face.size = actual;
        face.redstoneStatus = null;
        face.setupRedstoneStatus(level, worldPosition);
        setChanged();
        WDNetworkRegistry.sendToNear(level, worldPosition, audienceRadius(), new S2CMessageAddScreen(this, face));
    }

    /** The anchor's vanilla block update may still be waiting for the end of the tick. */
    public void sendFaceTo(ServerPlayer player, ScreenData face) {
        if (level != player.serverLevel() || isRemoved() || getScreen(face.side) != face) return;
        player.connection.send(new net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket(level, worldPosition));
        WDNetworkRegistry.sendToPlayer(player, new S2CMessageAddScreen(this, face));
    }

    public ScreenData getScreen(BlockSide side) {
        for (ScreenData scr : this.screens) {
            if (scr.side == side) {
                return scr;
            }
        }

        return null;
    }

    public int screenCount() {
        return this.screens.size();
    }

    public ScreenData getScreen(int idx) {
        return this.screens.get(idx);
    }

    public void clear() {
        for (ScreenData screen : this.screens) {
            screen.closeBrowser();
        }

        this.screens.clear();
        if (!this.level.isClientSide) {
            this.setChanged();
        }
    }

    public static String url(String url) throws IOException {
        return url;
    }

    public void setScreenURL(BlockSide side, String url) throws IOException {
        ScreenData scr = this.getScreen(side);
        if (scr == null) {
            Log.error("Attempt to change URL of non-existing screen on side %s", side.toString());
        } else {
            String weburl = url(url);
            weburl = WebDisplays.applyBlacklist(weburl);
            scr.url = weburl;
            scr.resetSyncState();
            if (this.level.isClientSide) {
                if (scr.browser != null) {
                    scr.browser.loadURL(weburl);
                }
            } else {
                WDNetworkRegistry.sendToNear(this.level, this.getBlockPos(), audienceRadius(), S2CMessageScreenUpdate.setURL(this, side, weburl));
                this.setChanged();
            }
        }
    }

    public void removeScreen(BlockSide side) {
        int idx = -1;

        for (int i = 0; i < this.screens.size(); i++) {
            if (this.screens.get(i).side == side) {
                idx = i;
                break;
            }
        }

        if (idx < 0) {
            Log.error("Tried to delete non-existing screen on side %s", side.toString());
        } else {
            if (this.level.isClientSide) {
                this.screens.get(idx).closeBrowser();
            } else {
                WDNetworkRegistry.sendToNear(this.level, this.getBlockPos(), audienceRadius(), S2CMessageScreenUpdate.turnOff(this.getBlockPos(), side));
            }

            this.screens.remove(idx);
            if (!this.level.isClientSide) {
                if (this.screens.isEmpty()) {
                    this.level.removeBlockEntity(this.getBlockPos());
                    this.level
                        .setBlockAndUpdate(
                            this.getBlockPos(),
                            (BlockState)((ScreenBlock)BlockRegistry.SCREEN_BLOCk.get()).defaultBlockState().setValue(ScreenBlock.hasTE, false)
                        );
                } else {
                    this.setChanged();
                }
            }
        }
    }

    public void setResolution(BlockSide side, Vector2i res) {
        if (res.x >= 1 && res.y >= 1) {
            ScreenData scr = this.getScreen(side);
            if (scr == null) {
                Log.error("Tried to change resolution of non-existing screen on side %s", side.toString());
            } else {
                scr.resolution = res;
                scr.clampResolution();
                if (this.level.isClientSide) {
                    WebDisplays.PROXY.screenUpdateResolutionInGui(new Vector3i(this.getBlockPos()), side, res);
                    scr.closeBrowser();
                } else {
                    WDNetworkRegistry.sendToNear(this.level, this.getBlockPos(), audienceRadius(), S2CMessageScreenUpdate.setResolution(this, side, res));
                    this.setChanged();
                }
            }
        } else {
            Log.warning("Call to TileEntityScreen.setResolution(%s) with suspicious values X=%d and Y=%d", side.toString(), res.x, res.y);
        }
    }

    private static Player getLaserUser(ScreenData scr) {
        if (scr.laserUser != null
            && (scr.laserUser.isRemoved() || !scr.laserUser.getItemInHand(InteractionHand.MAIN_HAND).getItem().equals(ItemRegistry.LASER_POINTER.get()))) {
            scr.laserUser = null;
        }

        return scr.laserUser;
    }

    private static void checkLaserUserRights(ScreenData scr) {
        if (scr.laserUser != null && (scr.rightsFor(scr.laserUser) & 2) == 0) {
            scr.laserUser = null;
        }
    }

    public void clearLaserUser(BlockSide side) {
        ScreenData scr = this.getScreen(side);
        if (scr != null) {
            scr.laserUser = null;
        }
    }

    public void click(BlockSide side, Vector2i vec) {
        ScreenData scr = this.getScreen(side);
        if (scr == null) {
            Log.error("Attempt click non-existing screen of side %s", side.toString());
        } else {
            if (this.level.isClientSide) {
                Log.warning("TileEntityScreen.click() from client side is useless...");
            } else if (getLaserUser(scr) == null) {
                WDNetworkRegistry.sendToNear(
                    this.level, this.getBlockPos(), audienceRadius(), S2CMessageScreenUpdate.click(this, side, ClickControl.ControlType.CLICK, vec)
                );
            }
        }
    }

    public void handleMouseEvent(BlockSide side, ClickControl.ControlType event, @Nullable Vector2i vec, int button) {
        if (button <= 1) {
            ScreenData scr = this.getScreen(side);
            if (scr == null) {
                Log.error("Attempt inject mouse events on non-existing screen of side %s", side.toString());
            } else {
                ScreenBrowser view = scr.browser;
                if (view != null) {
                    if (button == 1) {
                        button = 0;
                    } else if (button == 0) {
                        button = 1;
                    }

                    if (event == ClickControl.ControlType.CLICK) {
                        view.sendMouseMove(vec.x, vec.y);
                        view.sendMousePress(vec.x, vec.y, button);
                        view.sendMouseRelease(vec.x, vec.y, button);
                    } else if (event == ClickControl.ControlType.DOWN) {
                        view.sendMouseMove(vec.x, vec.y);
                        view.sendMousePress(vec.x, vec.y, button);
                    } else if (event == ClickControl.ControlType.MOVE) {
                        view.sendMouseMove(vec.x, vec.y);
                    } else if (event == ClickControl.ControlType.UP) {
                        view.sendMouseRelease(scr.lastMousePos.x, scr.lastMousePos.y, button);
                    }

                    view.setFocus(true);
                    if (vec != null) {
                        scr.lastMousePos.x = vec.x;
                        scr.lastMousePos.y = vec.y;
                    }
                }
            }
        }
    }

    @Override
    public boolean isValidBlockState(BlockState state) {
        // Changing only the anchor flag normally keeps the block entity on clients.
        // Retire that entity on a reset, even for a viewer outside the turn-off broadcast.
        // Server-side legacy anchors still need to reach onLoad for repair.
        return super.isValidBlockState(state) && (level == null || !level.isClientSide || state.getValue(ScreenBlock.hasTE));
    }

    @Override
    public void onLoad() {
        super.onLoad();
        this.loaded = true;
        if (this.level.isClientSide) {
            WebDisplays.PROXY.trackScreen(this, true);
        } else if (!screens.isEmpty() && !isRemoved()) {
            // Older builds could save WDScreens on an inactive anchor after a resize.
            // Keep that exact entity (including ownership, upgrades and room identity).
            var state = level.getBlockState(worldPosition);
            if (state.getBlock() instanceof ScreenBlock && !state.getValue(ScreenBlock.hasTE)
                    && level.getBlockEntity(worldPosition) == this) {
                level.setBlock(worldPosition, state.setValue(ScreenBlock.hasTE, true),
                        net.minecraft.world.level.block.Block.UPDATE_CLIENTS);
                finishAssembly();
                Log.info("Repaired inactive screen anchor at %s with %d face(s)", worldPosition, screens.size());
            }
        }
    }

    public void onChunkUnloaded() {
        if (this.level.isClientSide) {
            WebDisplays.PROXY.trackScreen(this, false);

            for (ScreenData scr : this.screens) {
                scr.closeBrowser();
            }
        }
    }

    private void updateAABB() {
        Vector3i origin = new Vector3i(this.getBlockPos());
        MutableAABB box = null;

        for (ScreenData scr : this.screens) {
            Vector3i f = scr.side.forward;
            int fx = Math.max(f.x, 0);
            int fy = Math.max(f.y, 0);
            int fz = Math.max(f.z, 0);
            int ox = 0;
            if (scr.side.equals(BlockSide.NORTH)) {
                ox = 1;
            }

            int oz = 0;
            if (scr.side.equals(BlockSide.EAST) || scr.side.equals(BlockSide.TOP) || scr.side.equals(BlockSide.BOTTOM)) {
                oz = 1;
            }

            if (box == null) {
                // Negative right/up axes must be ordered before combining faces.
                box = new MutableAABB();
                box.setAndCheck(
                    (double)(origin.x + fx + ox),
                    (double)(origin.y + fy),
                    (double)(origin.z + fz + oz),
                    (double)(origin.x + ox + scr.side.right.x * scr.size.x + fx + scr.side.up.x * scr.size.y),
                    (double)(origin.y + scr.side.right.y * scr.size.x + fy + scr.side.up.y * scr.size.y),
                    (double)(origin.z + oz + scr.side.right.z * scr.size.x + fz + scr.side.up.z * scr.size.y)
                );
            } else {
                box.expand(
                    (double)(origin.x + fx + ox),
                    (double)(origin.y + fy),
                    (double)(origin.z + fz + oz),
                    (double)(origin.x + ox + scr.side.right.x * scr.size.x + fx + scr.side.up.x * scr.size.y),
                    (double)(origin.y + scr.side.right.y * scr.size.x + fy + scr.side.up.y * scr.size.y),
                    (double)(origin.z + oz + scr.side.right.z * scr.size.x + fz + scr.side.up.z * scr.size.y)
                );
            }
        }

        if (box == null) {
            this.renderBB = new AABB(this.worldPosition);
        } else {
            this.renderBB = box.toMc();
        }
    }

    @Nonnull
    public AABB getRenderBoundingBox() {
        return this.renderBB;
    }

    public void updateClientSideURL(ScreenBrowser target, String url) {
        for (ScreenData scr : this.screens) {
            if (scr.browser == target) {
                if (net.montoyo.wd.gal.GalClient.url(scr) != null) return;
                boolean blacklisted = WebDisplays.isSiteBlacklisted(url);
                scr.url = blacklisted ? "mod://webdisplays/blacklisted.html" : url;
                var observed = VideoType.identify(scr.url);
                if (!scr.syncMedia.equals(observed == null ? "" : observed.key())) scr.resetSyncState();
                this.ytVolume = Float.POSITIVE_INFINITY;
                if (blacklisted && scr.browser != null) {
                    scr.browser.loadURL("mod://webdisplays/blacklisted.html");
                }
                break;
            }
        }
    }

    public void setRemoved() {
        super.setRemoved();
        if (this.level != null && this.level.isClientSide) {
            this.onChunkUnloaded();
        }
    }

    public void addFriend(ServerPlayer ply, BlockSide side, NameUUIDPair pair) {
        if (!this.level.isClientSide) {
            ScreenData scr = this.getScreen(side);
            if (scr == null) {
                Log.error("Tried to add friend to invalid screen side %s", side.toString());
                return;
            }

            if (!scr.friends.contains(pair)) {
                scr.friends.add(pair);
                new ScreenConfigData(new Vector3i(this.getBlockPos()), side, scr).updateOnly().sendToNear(this.level, this.getBlockPos());
                this.setChanged();
            }
        }
    }

    public void removeFriend(ServerPlayer ply, BlockSide side, NameUUIDPair pair) {
        if (!this.level.isClientSide) {
            ScreenData scr = this.getScreen(side);
            if (scr == null) {
                Log.error("Tried to remove friend from invalid screen side %s", side.toString());
                return;
            }

            if (scr.friends.remove(pair)) {
                checkLaserUserRights(scr);
                new ScreenConfigData(new Vector3i(this.getBlockPos()), side, scr).updateOnly().sendToNear(this.level, this.getBlockPos());
                this.setChanged();
            }
        }
    }

    public void setRights(ServerPlayer ply, BlockSide side, int fr, int or) {
        if (!this.level.isClientSide) {
            ScreenData scr = this.getScreen(side);
            if (scr == null) {
                Log.error("Tried to change rights of invalid screen on side %s", side.toString());
                return;
            }

            scr.friendRights = fr;
            scr.otherRights = or;
            checkLaserUserRights(scr);
            new ScreenConfigData(new Vector3i(this.getBlockPos()), side, scr).updateOnly().sendToNear(this.level, this.getBlockPos());
            this.setChanged();
        }
    }

    public void type(BlockSide side, String text, BlockPos soundPos) {
        this.type(side, text, soundPos, null);
    }

    public void type(BlockSide side, String text, BlockPos soundPos, @Nullable ServerPlayer sender) {
        ScreenData scr = this.getScreen(side);
        if (scr == null) {
            Log.error("Tried to type on invalid screen on side %s", side.toString());
        } else {
            if (this.level.isClientSide) {
                ScreenBrowser view = scr.browser;
                if (view != null) {
                    try {
                        view.setFocus(true);
                        if (text.startsWith("t")) {
                            for (int i = 1; i < text.length(); i++) {
                                char chr = text.charAt(i);
                                if (chr == 1) {
                                    break;
                                }

                                view.sendKeyTyped(chr, 0);
                            }
                        } else {
                            TypeData[] data = (TypeData[])WebDisplays.GSON.fromJson(text, TypeData[].class);

                            for (TypeData ev : data) {
                                switch (ev.getAction()) {
                                    case PRESS:
                                        view.sendKeyPress(ev.getKeyCode(), (long)ev.getScanCode(), ev.getModifier());
                                        break;
                                    case RELEASE:
                                        view.sendKeyRelease(ev.getKeyCode(), (long)ev.getScanCode(), ev.getModifier());
                                        break;
                                    case TYPE:
                                        view.sendKeyTyped((char)ev.getKeyCode(), ev.getModifier());
                                        break;
                                    default:
                                        throw new RuntimeException("Invalid type action '" + ev.getAction() + "'");
                                }
                            }
                        }
                    } catch (Throwable var12) {
                        Log.warningEx("Suspicious keyboard type packet received...", var12);
                    }
                }
            } else {
                if (net.montoyo.wd.gal.GalServer.active(this,side)) return;
                WDNetworkRegistry.sendToNear(this.level, this.getBlockPos(), audienceRadius(), S2CMessageScreenUpdate.type(this, side, text));
                if (soundPos != null) {
                    this.playSoundAt(WebDisplays.INSTANCE.soundTyping, soundPos, 0.25F, 1.0F);
                }
            }
        }
    }

    private void playSoundAt(SoundEvent snd, BlockPos at, float vol, float pitch) {
        double x = (double)at.getX();
        double y = (double)at.getY();
        double z = (double)at.getZ();
        this.level.playSound(null, x + 0.5, y + 0.5, z + 0.5, snd, SoundSource.BLOCKS, vol, pitch);
    }

    private static String safeName(ItemStack is) {
        return is.getItem().getName(is).getString();
    }

    public boolean addUpgrade(BlockSide side, ItemStack is, @Nullable Player player, boolean abortIfExisting) {
        if (this.level.isClientSide) {
            IUpgrade itemAsUpgrade = (IUpgrade)is.getItem();
            ScreenData scr = this.getScreen(side);
            ItemStack isCopy = is.copy();
            scr.upgrades.add(isCopy);
            itemAsUpgrade.onInstall(this, side, player, isCopy);
            return false;
        } else {
            ScreenData scr = this.getScreen(side);
            if (scr == null) {
                Log.error("Tried to add an upgrade on invalid screen on side %s", side.toString());
                return false;
            } else if (!(is.getItem() instanceof IUpgrade)) {
                Log.error(
                    "Tried to add a non-upgrade item %s to screen (%s does not implement IUpgrade)", safeName(is), is.getItem().getClass().getCanonicalName()
                );
                return false;
            } else if (scr.upgrades.size() >= 16) {
                Log.error(
                    "Can't insert upgrade %s in screen %s at %s: too many upgrades already!", safeName(is), side.toString(), this.getBlockPos().toString()
                );
                return false;
            } else {
                IUpgrade itemAsUpgrade = (IUpgrade)is.getItem();
                if (abortIfExisting && scr.upgrades.stream().anyMatch(otherStack -> itemAsUpgrade.isSameUpgrade(is, otherStack))) {
                    return false;
                } else {
                    ItemStack isCopy = is.copy();
                    isCopy.setCount(1);
                    scr.upgrades.add(isCopy);
                    if (player != null && !player.level().isClientSide) {
                        WDNetworkRegistry.sendToNear(this.level, this.getBlockPos(), audienceRadius(), S2CMessageScreenUpdate.upgrade(this, side, true, is));
                        itemAsUpgrade.onInstall(this, side, player, isCopy);
                        this.playSoundAt(WebDisplays.INSTANCE.soundUpgradeAdd, this.getBlockPos(), 1.0F, 1.0F);
                    }

                    this.setChanged();
                    return true;
                }
            }
        }
    }

    public boolean hasUpgrade(BlockSide side, ItemStack is) {
        ScreenData scr = this.getScreen(side);
        if (scr == null) {
            return false;
        } else if (!(is.getItem() instanceof IUpgrade)) {
            return false;
        } else {
            IUpgrade itemAsUpgrade = (IUpgrade)is.getItem();
            return scr.upgrades.stream().anyMatch(otherStack -> itemAsUpgrade.isSameUpgrade(is, otherStack));
        }
    }

    public boolean hasUpgrade(BlockSide side, DefaultUpgrade du) {
        ScreenData scr = this.getScreen(side);
        if (du == DefaultUpgrade.LASERMOUSE) {
            return scr != null && scr.upgrades.stream().anyMatch(du::matchesLaserMouse);
        } else if (du == DefaultUpgrade.REDINPUT) {
            return scr != null && scr.upgrades.stream().anyMatch(du::matchesRedInput);
        } else if (du == DefaultUpgrade.GPS) {
            return scr != null && scr.upgrades.stream().anyMatch(du::matchesGps);
        } else {
            return du != DefaultUpgrade.REDOUTPUT ? false : scr != null && scr.upgrades.stream().anyMatch(du::matchesRedOutput);
        }
    }

    public void removeUpgrade(BlockSide side, ItemStack is, @Nullable Player player) {
        if (!this.level.isClientSide) {
            ScreenData scr = this.getScreen(side);
            if (scr == null) {
                Log.error("Tried to remove an upgrade on invalid screen on side %s", side.toString());
            } else if (!(is.getItem() instanceof IUpgrade)) {
                Log.error(
                    "Tried to remove a non-upgrade item %s to screen (%s does not implement IUpgrade)",
                    safeName(is),
                    is.getItem().getClass().getCanonicalName()
                );
            } else {
                int idxToRemove = -1;
                IUpgrade itemAsUpgrade = (IUpgrade)is.getItem();

                for (int i = 0; i < scr.upgrades.size(); i++) {
                    if (itemAsUpgrade.isSameUpgrade(is, scr.upgrades.get(i))) {
                        idxToRemove = i;
                        break;
                    }
                }

                if (idxToRemove >= 0) {
                    this.dropUpgrade(scr.upgrades.get(idxToRemove), side, player);
                    scr.upgrades.remove(idxToRemove);
                    if (player != null && !player.level().isClientSide) {
                        WDNetworkRegistry.sendToNear(this.level, this.getBlockPos(), audienceRadius(), S2CMessageScreenUpdate.upgrade(this, side, false, is));
                        this.playSoundAt(WebDisplays.INSTANCE.soundUpgradeDel, this.getBlockPos(), 1.0F, 1.0F);
                    }

                    this.setChanged();
                } else {
                    Log.warning("Tried to remove non-existing upgrade %s to screen %s at %s", safeName(is), side.toString(), this.getBlockPos().toString());
                }
            }
        }
    }

    private void dropUpgrade(ItemStack is, BlockSide side, @Nullable Player ply) {
        if (!((IUpgrade)is.getItem()).onRemove(this, side, ply, is)) {
            boolean spawnDrop = true;
            if (ply != null && (ply.isCreative() || ply.addItem(is))) {
                spawnDrop = false;
            }

            if (spawnDrop) {
                Vector3f pos = new Vector3f((float)this.getBlockPos().getX(), (float)this.getBlockPos().getY(), (float)this.getBlockPos().getZ());
                pos.addMul(side.backward.toFloat(), 1.5F);
                if (this.level != null) {
                    this.level.addFreshEntity(new ItemEntity(this.level, (double)pos.x, (double)pos.y, (double)pos.z, is));
                }
            }
        }
    }

    private ScreenData getScreenForLaserOp(BlockSide side, Player ply) {
        if (this.level.isClientSide) {
            return null;
        } else {
            ScreenData scr = this.getScreen(side);
            if (scr == null) {
                Log.debug("Ignoring pointer event for a removed screen face %s", side);
                return null;
            } else {
                return (scr.rightsFor(ply) & 2) == 0 ? null : scr;
            }
        }
    }

    // The sender already applied the event locally. Forward the existing directional
    // laser packet so remote clients also receive the correct button and a coordinate-free UP.
    private void relayPointer(BlockSide side, Player sender, LaserControl control) {
        var packet = S2CMessageScreenUpdate.fromControl(this, side, control);
        WDNetworkRegistry.sendToNearExcept(level, getBlockPos(), audienceRadius(), packet, sender);
    }

    public void laserDownMove(BlockSide side, Player ply, Vector2i pos, boolean down, int button) {
        ScreenData scr = getScreenForLaserOp(side, ply);
        if (scr == null || pos == null || !net.montoyo.wd.compat.ScreenSpace.near(ply, getBlockPos(), 64)
                || pos.x < 0 || pos.y < 0 || pos.x >= (scr.rotation.isVertical ? scr.resolution.y : scr.resolution.x)
                || pos.y >= (scr.rotation.isVertical ? scr.resolution.x : scr.resolution.y)) return;
        if (net.montoyo.wd.gal.GalServer.active(this,side)) {
            if (!down && button == -1 && ply instanceof ServerPlayer player)
                net.montoyo.wd.gal.GalServer.hover(this, side, player, pos);
            return;
        }
        if (down && (button == 0 || button == 1))
            relayPointer(side, ply, new LaserControl(LaserControl.ControlType.DOWN, pos, button));
        else if (!down && button == -1)
            relayPointer(side, ply, new LaserControl(LaserControl.ControlType.MOVE, pos));
    }

    public void laserUp(BlockSide side, Player ply, int button) {
        if (net.montoyo.wd.gal.GalServer.active(this,side)) return;
        if ((button != 0 && button != 1) || getScreenForLaserOp(side, ply) == null) return;
        relayPointer(side, ply, new LaserControl(LaserControl.ControlType.UP, null, button));
    }

    public void onDestroy(@Nullable Player ply) {
        for (ScreenData scr : this.screens) {
            scr.upgrades.forEach(is -> this.dropUpgrade(is, scr.side, ply));
            scr.upgrades.clear();
        }

        WDNetworkRegistry.sendToNear(this.level, this.getBlockPos(), audienceRadius(), S2CMessageScreenUpdate.turnOff(this.getBlockPos(), null));
        this.screens.clear();
    }

    public void disableScreen(BlockSide side) {
        ScreenData remove = null;

        for (ScreenData screen : this.screens) {
            if (screen.side == side) {
                remove = screen;
                break;
            }
        }

        if (remove != null) {
            if (this.level != null && !this.level.isClientSide) {
                ScreenData scrn = remove;
                remove.upgrades.forEach(is -> this.dropUpgrade(is, scrn.side, null));
            }

            remove.upgrades.clear();
            remove.closeBrowser();

            this.screens.remove(remove);
        }
    }

    public void setOwner(BlockSide side, Player newOwner) {
        if (this.level.isClientSide) {
            Log.error("Called TileEntityScreen.setOwner() on client...");
        } else if (newOwner == null) {
            Log.error("Called TileEntityScreen.setOwner() with null owner");
        } else {
            ScreenData scr = this.getScreen(side);
            if (scr == null) {
                Log.error("Called TileEntityScreen.setOwner() on invalid screen on side %s", side.toString());
            } else {
                scr.owner = new NameUUIDPair(newOwner.getGameProfile());
                WDNetworkRegistry.sendToNear(this.level, this.getBlockPos(), audienceRadius(), S2CMessageScreenUpdate.owner(this, side, scr.owner));
                checkLaserUserRights(scr);
                this.setChanged();
            }
        }
    }

    public void setRotation(BlockSide side, Rotation rot) {
        ScreenData scr = this.getScreen(side);
        if (scr == null) {
            Log.error("Trying to change rotation of invalid screen on side %s", side.toString());
        } else {
            if (this.level.isClientSide) {
                boolean oldWasVertical = scr.rotation.isVertical;
                scr.rotation = rot;
                WebDisplays.PROXY.screenUpdateRotationInGui(new Vector3i(this.getBlockPos()), side, rot);
                if (scr.browser != null && oldWasVertical != rot.isVertical) {
                    scr.closeBrowser();
                }
            } else {
                scr.rotation = rot;
                WDNetworkRegistry.sendToNear(this.level, this.getBlockPos(), audienceRadius(), S2CMessageScreenUpdate.rotation(this, side, rot));
                this.setChanged();
            }
        }
    }

    public void setAutoVolume(BlockSide side, boolean av) {
        ScreenData scr = this.getScreen(side);
        if (scr == null) {
            Log.error("Trying to toggle auto-volume on invalid screen (side %s)", side.toString());
        } else {
            scr.autoVolume = av;
            if (!this.level.isClientSide) {
                WDNetworkRegistry.sendToNear(this.level, this.getBlockPos(), audienceRadius(), S2CMessageScreenUpdate.autoVolume(this, side, av));
                this.setChanged();
            }
        }
    }

    public void setSyncEnabled(BlockSide side, boolean enabled) {
        ScreenData scr = this.getScreen(side);
        if (scr == null) {
            Log.error("Trying to toggle sync enabled on invalid screen (side %s)", side.toString());
        } else {
            scr.userSyncEnabled = enabled;
            scr.resetSyncState();
            if (!this.level.isClientSide) {
                this.setChanged();
                broadcastToWatchers(side, new net.montoyo.wd.controls.builtin.SyncConfigControl(enabled));
            }
        }
    }

    public double audienceRadius() {
        double radius = 64.0;
        for (ScreenData face : screens)
            radius = Math.max(radius, ScreenRange.audience(face.size.x, face.size.y));
        return radius;
    }

    public void deactivate() {
        this.loaded = false;
        for (ScreenData screen : this.screens) {
            screen.inViewRange = false;
            screen.closeBrowser();
        }
    }

    public void broadcastToWatchers(BlockSide side, ScreenControl control) {
        if (this.level.isClientSide) {
            Log.error("broadcastToWatchers called on client side");
        } else {
            WDNetworkRegistry.sendToNear(this.level, this.getBlockPos(), audienceRadius(), S2CMessageScreenUpdate.fromControl(this, side, control));
        }
    }

    public void activate() {
        this.loaded = true;
        for (ScreenData screen : this.screens) {
            if (screen.browser == null) {
                screen.createBrowser(this, false);
            }
        }
    }

    public void interact(BlockHitResult result, Consumer<Vector2i> func) {
        if (result == null || result.getType() != Type.BLOCK || isRemoved() || level == null
                || !level.isClientSide() || level != Minecraft.getInstance().level || !isLoaded()) return;
        BlockState state = this.getBlockState();
        if (state.getBlock() instanceof ScreenBlock) {
            Vector3i pos = new Vector3i(result.getBlockPos());
            BlockSide side = BlockSide.values()[result.getDirection().ordinal()];
            Multiblock.findOrigin(Minecraft.getInstance().level, pos, side, null);
            if (!pos.equalsBlockPos(getBlockPos())) return;
            Vector2i pixel = pointerPixel(side, result.getLocation());
            if (pixel != null) func.accept(pixel);
        }
    }

    // The ray already returned the screen's storage-space hit (also on Sable).
    // Subtract the anchor in double precision before converting to screen pixels.
    @Nullable
    public Vector2i pointerPixel(BlockSide side, Vec3 point) {
        ScreenData scr = getScreen(side);
        if (scr == null || scr.browser == null || scr.resolution.x <= 0 || scr.resolution.y <= 0) return null;
        BlockPos origin = getBlockPos();
        Vector2i pixel = new Vector2i();
        if (!ScreenBlock.hit2pixels(side, origin, new Vector3i(origin), scr,
                (float)(point.x - origin.getX()), (float)(point.y - origin.getY()),
                (float)(point.z - origin.getZ()), pixel)) return null;
        // The right and bottom edges are inclusive in hit2pixels.
        pixel.x = Math.min(pixel.x, (scr.rotation.isVertical ? scr.resolution.y : scr.resolution.x) - 1);
        pixel.y = Math.min(pixel.y, (scr.rotation.isVertical ? scr.resolution.x : scr.resolution.y) - 1);
        return pixel;
    }

    public BlockHitResult trace(BlockSide side, Vec3 start, Vec3 look) {
        AABB box = this.getRenderBoundingBox();
        double pHitDistance = box.distanceToSqr(start) + 2.0;
        Vec3 vec32 = start.add(look.x * pHitDistance, look.y * pHitDistance, look.z * pHitDistance);
        box = box.move((double)(-this.getBlockPos().getX()), (double)(-this.getBlockPos().getY()), (double)(-this.getBlockPos().getZ()));
        BlockHitResult bhr = AABB.clip(Arrays.asList(box), start, vec32, this.getBlockPos());
        if (bhr == null || bhr.getType() != Type.BLOCK || bhr.getDirection().ordinal() != side.ordinal()) {
            bhr = AABB.clip(Arrays.asList(box), vec32, start, this.getBlockPos());
            if (bhr == null || bhr.getType() != Type.BLOCK || bhr.getDirection().ordinal() != side.ordinal()) {
                return BlockHitResult.miss(
                    vec32, bhr == null ? Direction.getNearest(look.x, look.y, look.z).getOpposite() : bhr.getDirection(), this.getBlockPos()
                );
            }
        }

        return bhr;
    }
}
