/*
 * Copyright (C) 2019 BARBOTIN Nicolas
 */

// Recovered for KrkrCraft from the installed WebDisplays REMASTER 2.1.0 (MIT).
package net.montoyo.wd.client;

import net.montoyo.wd.compat.ScreenSpace;
import net.montoyo.wd.config.ClientConfig;
import net.montoyo.wd.entity.ScreenRange;

import com.cinemamod.mcef.MCEF;
import com.cinemamod.mcef.MCEFBrowser;
import com.mojang.authlib.GameProfile;
import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.GlStateManager.DestFactor;
import com.mojang.blaze3d.platform.GlStateManager.SourceFactor;
import com.mojang.blaze3d.systems.RenderSystem;
import java.io.IOException;
import java.lang.reflect.Field;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import javax.annotation.Nonnull;
import net.minecraft.advancements.Advancement;
import net.minecraft.advancements.AdvancementHolder;
import net.minecraft.advancements.AdvancementProgress;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.multiplayer.ClientAdvancements;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderers;
import net.minecraft.core.BlockPos;
import net.minecraft.core.NonNullList;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.packs.resources.ReloadableResourceManager;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.ClipContext.Block;
import net.minecraft.world.level.ClipContext.Fluid;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.HitResult.Type;
import net.montoyo.wd.SharedProxy;
import net.montoyo.wd.WebDisplays;
import net.montoyo.wd.block.ScreenBlock;
import net.montoyo.wd.client.gui.GuiMinePad;
import net.montoyo.wd.client.gui.GuiScreenConfig;
import net.montoyo.wd.client.gui.GuiSetURL2;
import net.montoyo.wd.client.gui.RenderRecipe;
import net.montoyo.wd.client.gui.WDScreen;
import net.montoyo.wd.client.gui.loading.GuiLoader;
import net.montoyo.wd.client.renderers.IItemRenderer;
import net.montoyo.wd.client.renderers.LaserPointerRenderer;
import net.montoyo.wd.client.renderers.MinePadRenderer;
import net.montoyo.wd.client.renderers.ScreenModelLoader;
import net.montoyo.wd.client.renderers.ScreenRenderer;
import net.montoyo.wd.config.CommonConfig;
import net.montoyo.wd.core.HasAdvancement;
import net.montoyo.wd.data.GuiData;
import net.montoyo.wd.data.ScreenConfigData;
import net.montoyo.wd.entity.ScreenBlockEntity;
import net.montoyo.wd.entity.ScreenData;
import net.montoyo.wd.item.ItemLaserPointer;
import net.montoyo.wd.item.ItemMinePad2;
import net.montoyo.wd.item.WDItem;
import net.montoyo.wd.miniserv.client.Client;
import net.montoyo.wd.net.client_bound.S2CMessageAddScreen;
import net.montoyo.wd.net.WDNetworkRegistry;
import net.montoyo.wd.registry.BlockRegistry;
import net.montoyo.wd.registry.ItemRegistry;
import net.montoyo.wd.registry.TileRegistry;
import net.montoyo.wd.utilities.Log;
import net.montoyo.wd.utilities.Multiblock;
import net.montoyo.wd.utilities.browser.WDBrowser;
import net.montoyo.wd.utilities.browser.WDClientBrowser;
import net.montoyo.wd.utilities.browser.handlers.DisplayHandler;
import net.montoyo.wd.utilities.browser.handlers.WDRouter;
import net.montoyo.wd.utilities.data.BlockSide;
import net.montoyo.wd.utilities.data.Rotation;
import net.montoyo.wd.utilities.math.Vector2i;
import net.montoyo.wd.utilities.math.Vector3i;
import net.montoyo.wd.utilities.serialization.NameUUIDPair;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.event.RenderHandEvent;
import net.neoforged.neoforge.client.event.InputEvent.MouseButton.Pre;
import net.neoforged.neoforge.client.event.ModelEvent.RegisterGeometryLoaders;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.LevelEvent.Unload;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import org.cef.browser.CefBrowser;
import org.cef.browser.CefMessageRouter;
import org.cef.misc.CefCursorType;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

public class ClientProxy extends SharedProxy implements ResourceManagerReloadListener {
    private static ClientProxy INSTANCE;
    private Minecraft mc;
    private MinePadRenderer minePadRenderer;
    private LaserPointerRenderer laserPointerRenderer;
    private Screen nextScreen;
    private record PendingConfig(Level level, Screen parent, ScreenConfigData config, int deadline) {}
    private PendingConfig pendingConfig;
    private int configTick;
    private boolean isF1Down;
    private int miniservPort;
    private boolean msClientStarted;
    private final Field advancementToProgressField = findAdvancementToProgressField();
    private ClientAdvancements lastAdvMgr;
    private Map advancementToProgress;
    private final ArrayList<ScreenBlockEntity> screenTracking = new ArrayList<>();
    private final HashMap<UUID, ClientProxy.PadData> padMap = new HashMap<>();
    private final ArrayList<ClientProxy.PadData> padList = new ArrayList<>();
    private int minePadTickCounter = 0;

    public ClientProxy() {
        INSTANCE = this;
    }

    public static void renderCrosshair(Options options, int screenWidth, int screenHeight, int offset, GuiGraphics poseStack, CallbackInfo ci) {
        ItemStack stack = Minecraft.getInstance().player.getItemInHand(InteractionHand.MAIN_HAND);
        ItemStack stack1 = Minecraft.getInstance().player.getItemInHand(InteractionHand.OFF_HAND);
        if (stack.getItem() instanceof ItemMinePad2) {
            float sign = 1.0F;
            if (Minecraft.getInstance().player.getMainArm() == HumanoidArm.LEFT) {
                sign = -1.0F;
            }

            if (!MinePadRenderer.renderAtSide(sign)) {
                ci.cancel();
                return;
            }
        } else if (stack1.getItem() instanceof ItemMinePad2) {
            float signx = -1.0F;
            if (Minecraft.getInstance().player.getMainArm() == HumanoidArm.LEFT) {
                signx = 1.0F;
            }

            if (!MinePadRenderer.renderAtSide(signx)) {
                ci.cancel();
                return;
            }
        }

        if (stack.getItem() instanceof ItemLaserPointer || stack1.getItem() instanceof ItemLaserPointer) {
            if (!LaserPointerRenderer.isOn()) {
                RenderSystem.blendFuncSeparate(SourceFactor.ONE_MINUS_DST_COLOR, DestFactor.ONE_MINUS_SRC_COLOR, SourceFactor.ONE, DestFactor.ZERO);
                poseStack.blit(
                    ResourceLocation.parse("webdisplays:textures/gui/cursors.png"),
                    (screenWidth - 15) / 2,
                    (screenHeight - 15) / 2,
                    offset,
                    240.0F,
                    240.0F,
                    15,
                    15,
                    256,
                    256
                );
                ci.cancel();
            } else {
                Minecraft mc = Minecraft.getInstance();
                BlockHitResult result = raycast(64.0);
                BlockPos bpos = result.getBlockPos();
                if (result.getType() == Type.BLOCK && mc.level.getBlockState(bpos).getBlock() == BlockRegistry.SCREEN_BLOCk.get()) {
                    Vector3i pos = new Vector3i(result.getBlockPos());
                    BlockSide side = BlockSide.values()[result.getDirection().ordinal()];
                    Multiblock.findOrigin(mc.level, pos, side, null);
                    if (!(mc.level.getBlockEntity(pos.toBlock()) instanceof ScreenBlockEntity te)) return;
                    ScreenData sc = te.getScreen(side);
                    if (sc != null) {
                        int coordX = sc.mouseType * 15;
                        int coordY = coordX / 255;
                        coordX -= coordY * 255;
                        coordY *= 15;
                        if (sc.mouseType >= CefCursorType.NOT_ALLOWED.ordinal()) {
                            coordX -= 15;
                        }

                        RenderSystem.blendFuncSeparate(SourceFactor.ONE_MINUS_DST_COLOR, DestFactor.ONE_MINUS_SRC_COLOR, SourceFactor.ONE, DestFactor.ZERO);
                        poseStack.blit(
                            ResourceLocation.parse("webdisplays:textures/gui/cursors.png"),
                            (screenWidth - 15) / 2,
                            (screenHeight - 15) / 2,
                            offset,
                            (float)coordX,
                            (float)coordY,
                            15,
                            15,
                            256,
                            256
                        );
                        ci.cancel();
                    }
                } else {
                    RenderSystem.blendFuncSeparate(SourceFactor.ONE_MINUS_DST_COLOR, DestFactor.ONE_MINUS_SRC_COLOR, SourceFactor.ONE, DestFactor.ZERO);
                    poseStack.blit(
                        ResourceLocation.parse("webdisplays:textures/gui/cursors.png"),
                        (screenWidth - 15) / 2,
                        (screenHeight - 15) / 2,
                        offset,
                        240.0F,
                        240.0F,
                        15,
                        15,
                        256,
                        256
                    );
                    ci.cancel();
                }
            }
        }
    }

    public List<ScreenBlockEntity> getScreens() {
        return this.screenTracking;
    }

    public List<ClientProxy.PadData> getPads() {
        return this.padList;
    }

    public static void onClientSetup(FMLClientSetupEvent event) {
        BlockEntityRenderers.register((BlockEntityType)TileRegistry.SCREEN_BLOCK_ENTITY.get(), new ScreenRenderer.ScreenRendererProvider());
    }

    public static void onModelRegistryEvent(RegisterGeometryLoaders event) {
        event.register(ScreenModelLoader.SCREEN_LOADER, new ScreenModelLoader());
    }

    @Override
    public void preInit() {
        super.preInit();
        this.mc = Minecraft.getInstance();
        NeoForge.EVENT_BUS.register(this);
    }

    @Override
    public void init() {
        MCEF.scheduleForInit(cef -> onCefInit());
    }

    private void onCefInit() {
        this.minePadRenderer = new MinePadRenderer();
        this.laserPointerRenderer = new LaserPointerRenderer();
        if (MCEF.isInitialized()) {
            MCEF.getApp().getHandle().registerSchemeHandlerFactory("webdisplays", "", (browser, frame, url, request) -> new WDScheme(request.getURL()));
            MCEF.getClient().addDisplayHandler(DisplayHandler.INSTANCE);
            MCEF.getClient().addLoadHandler(net.montoyo.wd.client.audio.ScreenVolume.LOAD);
            MCEF.getClient().addLoadHandler(WDClientBrowser.LINKS);
            MCEF.getClient().getHandle().addLifeSpanHandler(WDClientBrowser.LIFETIME);
            MCEF.getClient().getHandle().addMessageRouter(CefMessageRouter.create(WDRouter.INSTANCE));
            findAdvancementToProgressField();
        }
    }

    private boolean inRange(ScreenBlockEntity panel, ScreenData screen) {
        double d2 = ScreenSpace.distanceSquared(panel.getLevel(), panel.getBlockPos(), screen, mc.player.getEyePosition());
        return ScreenRange.active(screen.size.x, screen.size.y, d2, screen.inViewRange,
                ClientConfig.loadDistance, ClientConfig.unloadDistance);
    }

    @Override
    public void createScreenBrowser(ScreenBlockEntity panel, ScreenData screen, boolean animate) {
        if (!MCEF.isInitialized() || mc.player == null || mc.level == null
                || panel.getLevel() != mc.level || !mc.level.hasChunkAt(panel.getBlockPos())
                || mc.level.getBlockEntity(panel.getBlockPos()) != panel
                || !inRange(panel, screen)) return;
        screen.inViewRange = true;
        trackScreen(panel, true);
        String gameURL = net.montoyo.wd.gal.GalClient.url(screen);
        WDClientBrowser browser = WDBrowser.createBrowser(gameURL != null ? gameURL :
                WebDisplays.applyBlacklist(screen.url != null ? screen.url : "https://www.google.com"), false);
        screen.browser = browser;
        if (screen.rotation.isVertical) browser.resize(screen.resolution.y, screen.resolution.x);
        else browser.resize(screen.resolution.x, screen.resolution.y);
        browser.setCursorChangeListener(type -> screen.mouseType = type);
        net.montoyo.wd.utilities.browser.InWorldQueries.attach(panel, screen.side, browser);
        screen.doTurnOnAnim = animate;
        screen.turnOnTime = System.currentTimeMillis();
    }

    @Override
    public void postInit() {
        ((ReloadableResourceManager)this.mc.getResourceManager()).registerReloadListener(this);
    }

    @Override
    public Level getWorld(ResourceKey<Level> dim) {
        Level ret = this.mc.level;
        if (ret != null) {
            if (!ret.dimension().equals(dim)) {
                throw new RuntimeException("Can't get non-current dimension " + dim + " from client.");
            } else {
                return ret;
            }
        } else {
            throw new RuntimeException("Level on client is null");
        }
    }

    @Override
    public void enqueue(Runnable r) {
        this.mc.submit(r);
    }

    @Override
    public void displayGui(GuiData data) {
        if (mc.level == null) return;
        if (data instanceof ScreenConfigData config && !config.onlyUpdate && !faceAvailable(config)) {
            pendingConfig = new PendingConfig(mc.level, mc.screen, config, configTick + 60);
            return;
        }
        if (!(data instanceof ScreenConfigData cfg && cfg.onlyUpdate)) pendingConfig = null;
        Screen gui = data.createGui(this.mc.screen, this.mc.level);
        if (gui != null) {
            this.mc.setScreen(gui);
        }
    }

    @Override
    public void trackScreen(ScreenBlockEntity tes, boolean track) {
        int idx = -1;

        for (int i = 0; i < this.screenTracking.size(); i++) {
            if (this.screenTracking.get(i) == tes) {
                idx = i;
                break;
            }
        }

        if (track) {
            if (idx < 0) {
                this.screenTracking.add(tes);
            }
        } else if (idx >= 0) {
            this.screenTracking.remove(idx);
        }
    }

    @Override
    public void onAutocompleteResult(NameUUIDPair[] pairs) {
        if (this.mc.screen != null && this.mc.screen instanceof WDScreen screen) {
            if (pairs.length == 0) {
                screen.onAutocompleteFailure();
            } else {
                screen.onAutocompleteResult(pairs);
            }
        }
    }

    @Override
    public GameProfile[] getOnlineGameProfiles() {
        return new GameProfile[]{this.mc.player.getGameProfile()};
    }

    @Override
    public void screenUpdateResolutionInGui(Vector3i pos, BlockSide side, Vector2i res) {
        if (this.mc.screen != null && this.mc.screen instanceof GuiScreenConfig gsc && gsc.isForBlock(pos.toBlock(), side)) {
            gsc.updateResolution(res);
        }
    }

    @Override
    public void screenUpdateRotationInGui(Vector3i pos, BlockSide side, Rotation rot) {
        if (this.mc.screen != null && this.mc.screen instanceof GuiScreenConfig gsc && gsc.isForBlock(pos.toBlock(), side)) {
            gsc.updateRotation(rot);
        }
    }

    public void screenUpdateSyncEnabledInGui(Vector3i pos, BlockSide side, boolean enabled) {
        if (this.mc.screen != null && this.mc.screen instanceof GuiScreenConfig gsc && gsc.isForBlock(pos.toBlock(), side)) {
            gsc.updateSyncEnabled(enabled);
        }
    }

    @Override
    public void displaySetPadURLGui(ItemStack is, String padURL) {
        this.mc.setScreen(new GuiSetURL2(is, padURL));
    }

    @Override
    public void openMinePadGui(UUID padId) {
        ClientProxy.PadData pd = this.padMap.get(padId);
        if (pd != null && pd.view != null) {
            this.mc.setScreen(new GuiMinePad(pd));
        }
    }

    @Nonnull
    @Override
    public HasAdvancement hasClientPlayerAdvancement(@Nonnull ResourceLocation rl) {
        if (this.advancementToProgressField != null && this.mc.player != null && this.mc.player.connection != null) {
            ClientAdvancements cam = this.mc.player.connection.getAdvancements();
            AdvancementHolder advHolder = cam.get(rl);
            if (advHolder == null) {
                return HasAdvancement.DONT_KNOW;
            } else {
                Advancement adv = advHolder.value();
                if (this.lastAdvMgr != cam) {
                    this.lastAdvMgr = cam;

                    try {
                        this.advancementToProgress = (Map)this.advancementToProgressField.get(cam);
                    } catch (Throwable var6) {
                        Log.warningEx("Could not get ClientAdvancementManager.advancementToProgress field", var6);
                        this.advancementToProgress = null;
                        return HasAdvancement.DONT_KNOW;
                    }
                }

                if (this.advancementToProgress == null) {
                    return HasAdvancement.DONT_KNOW;
                } else {
                    Object progress = this.advancementToProgress.get(adv);
                    if (progress == null) {
                        return HasAdvancement.NO;
                    } else if (!(progress instanceof AdvancementProgress)) {
                        Log.warning("The ClientAdvancementManager.advancementToProgress map does not contain AdvancementProgress instances");
                        this.advancementToProgress = null;
                        return HasAdvancement.DONT_KNOW;
                    } else {
                        return ((AdvancementProgress)progress).isDone() ? HasAdvancement.YES : HasAdvancement.NO;
                    }
                }
            }
        } else {
            return HasAdvancement.DONT_KNOW;
        }
    }

    @Override
    public MinecraftServer getServer() {
        return this.mc.getSingleplayerServer();
    }

    @Override
    public void setMiniservClientPort(int port) {
        this.miniservPort = port;
    }

    @Override
    public void startMiniservClient() {
        if (this.miniservPort <= 0) {
            Log.warning("Can't start miniserv client: miniserv is disabled");
        } else if (this.mc.player == null) {
            Log.warning("Can't start miniserv client: player is null");
        } else {
            SocketAddress saddr = this.mc.player.connection.getConnection().channel().remoteAddress();
            if (saddr == null || !(saddr instanceof InetSocketAddress)) {
                Log.warning("Miniserv client: remote address is not inet, assuming local address");
                saddr = new InetSocketAddress("127.0.0.1", 1234);
            }

            InetSocketAddress msAddr = new InetSocketAddress(((InetSocketAddress)saddr).getAddress(), this.miniservPort);
            Client.getInstance().start(msAddr);
            this.msClientStarted = true;
        }
    }

    @Override
    public boolean isMiniservDisabled() {
        return this.miniservPort <= 0;
    }

    @Override
    public void closeGui(BlockPos bp, BlockSide bs) {
        if (this.mc.screen instanceof WDScreen scr && scr.isForBlock(bp, bs)) {
            this.mc.setScreen(null);
        }
    }

    @Override
    public void renderRecipes() {
        this.nextScreen = new RenderRecipe();
    }

    @Override
    public boolean isShiftDown() {
        return Screen.hasShiftDown();
    }

    public void onResourceManagerReload(ResourceManager resourceManager) {
        Log.info("Resource manager reload: clearing GUI cache...");
        GuiLoader.clearCache();
    }

    private boolean faceAvailable(ScreenConfigData config) {
        var origin = config.pos.toBlock();
        return mc.level != null && mc.level.hasChunkAt(origin)
                && mc.level.getBlockEntity(origin) instanceof ScreenBlockEntity panel
                && !panel.isRemoved() && panel.getScreen(config.side) != null;
    }

    private void tickConfig() {
        ++configTick;
        var wait = pendingConfig;
        if (wait == null) return;
        if (mc.level != wait.level || mc.screen != wait.parent || mc.player == null) {
            pendingConfig = null;
        } else if (faceAvailable(wait.config)) {
            pendingConfig = null;
            displayGui(wait.config);
        } else if (configTick >= wait.deadline) {
            pendingConfig = null;
            Log.warning("Missing display face for settings at %s, %s", wait.config.pos, wait.config.side);
            mc.player.displayClientMessage(net.minecraft.network.chat.Component.translatable("webdisplays.screen.retry"), true);
        }
    }

    private void tickScreens() {
        WDClientBrowser.tickOwned(mc.level);
        if (mc.player == null || mc.level == null) {
            if (!screenTracking.isEmpty() || !padList.isEmpty()) releaseWorld(null);
            return;
        }
        for (int i = screenTracking.size() - 1; i >= 0; --i) {
            ScreenBlockEntity screen = screenTracking.get(i);
            if (screen.isRemoved() || screen.getLevel() != mc.level || !mc.level.hasChunkAt(screen.getBlockPos())
                    || mc.level.getBlockEntity(screen.getBlockPos()) != screen) {
                screenTracking.remove(i);
                screen.deactivate();
                continue;
            }
            if (screen.screenCount() == 0) continue;
            boolean any = false;
            for (int face = 0; face < screen.screenCount(); ++face) {
                ScreenData data = screen.getScreen(face);
                data.inViewRange = inRange(screen, data);
                if (data.inViewRange) any = true;
                else if (data.browser != null) data.closeBrowser();
            }
            if (!any && screen.isLoaded()) screen.deactivate();
            else if (any && !screen.isLoaded()) screen.activate();
        }
        if (CommonConfig.VideoSync.enabled) tickVideoSync();
    }

    private void releaseWorld(Level level) {
        S2CMessageAddScreen.discardPending(level, null);
        if (level == null || pendingConfig != null && pendingConfig.level == level) pendingConfig = null;
        for (int i = screenTracking.size() - 1; i >= 0; i--) {
            if (level == null || screenTracking.get(i).getLevel() == level) screenTracking.remove(i).unload();
        }
        for (int i = padList.size() - 1; i >= 0; --i) {
            var pad = padList.get(i);
            if (level != null && pad.level != level) continue;
            WDClientBrowser.release(pad.view);
            pad.view = null;
            padMap.remove(pad.id);
            padList.remove(i);
        }
        WDClientBrowser.closeWorld(level);
        nextScreen = null;
        LaserPointerInput.deselect(mc);
    }

    @SubscribeEvent
    public void onLogout(net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent.LoggingOut ev) {
        mc.execute(() -> {
            releaseWorld(null);
            stopMiniServClient();
        });
    }

    private void stopMiniServClient() {
        if (!msClientStarted) return;
        msClientStarted = false;
        Client.getInstance().stop();
    }

    private void tickVideoSync() {
        long now = net.montoyo.wd.controls.builtin.VideoSyncControl.now();
        for (ScreenBlockEntity screen : screenTracking) {
            if (!screen.isLoaded()) continue;
            for (int i = 0; i < screen.screenCount(); i++) VideoPlayerSync.tick(screen.getScreen(i), now);
        }
    }

    @SubscribeEvent
    public void onLaserFrame(net.neoforged.neoforge.client.event.RenderFrameEvent.Pre event) {
        LaserPointerInput.frame(mc);
    }

    @SubscribeEvent
    public void onTick(net.neoforged.neoforge.client.event.ClientTickEvent.Post ev) {
        S2CMessageAddScreen.tickPending(this.mc.level);
        tickConfig();
        tickScreens();
        if (InputConstants.isKeyDown(Minecraft.getInstance().getWindow().getWindow(), 290)) {
            if (!this.isF1Down) {
                this.isF1Down = true;
                String wikiName = null;
                if (this.mc.screen instanceof WDScreen) {
                    wikiName = ((WDScreen)this.mc.screen).getWikiPageName();
                } else if (this.mc.screen instanceof AbstractContainerScreen) {
                    Slot slot = ((AbstractContainerScreen)this.mc.screen).getSlotUnderMouse();
                    if (slot != null && slot.hasItem() && slot.getItem().getItem() instanceof WDItem) {
                        wikiName = ((WDItem)slot.getItem().getItem()).getWikiName(slot.getItem());
                    }
                }
            }
        } else if (this.isF1Down) {
            this.isF1Down = false;
        }

        if (this.nextScreen != null && this.mc.screen == null) {
            this.mc.setScreen(this.nextScreen);
            this.nextScreen = null;
        }

        if (++this.minePadTickCounter >= 10) {
            this.minePadTickCounter = 0;
            Player ep = this.mc.player;

            for (ClientProxy.PadData pd : this.padList) {
                pd.isInHotbar = false;
            }

            if (ep != null) {
                this.updateInventory(ep.getInventory().items, ep.getItemInHand(InteractionHand.MAIN_HAND), 9);
                this.updateInventory(ep.getInventory().offhand, ep.getItemInHand(InteractionHand.OFF_HAND), 1);
            }

            for (int i = this.padList.size() - 1; i >= 0; i--) {
                ClientProxy.PadData pd = this.padList.get(i);
                if (!pd.isInHotbar) {
                    WDClientBrowser.release(pd.view);
                    pd.view = null;
                    this.padList.remove(i);
                    this.padMap.remove(pd.id);
                }
            }
        }

        if (LaserPointerRenderer.isOn()) {
            LaserPointerInput.tick(this.mc);
        } else {
            LaserPointerInput.deselect(this.mc);
        }

        if (mc.player == null) stopMiniServClient();
    }

    @SubscribeEvent
    public void onRenderPlayerHand(RenderHandEvent ev) {
        if (net.montoyo.wd.gal.RemoteModel.renderInFront(ev)) {
            ev.setCanceled(true);
            return;
        }
        Item item = ev.getItemStack().getItem();
        if (ItemRegistry.MINEPAD.isBound() && ItemRegistry.LASER_POINTER.isBound()) {
            IItemRenderer renderer;
            if (item == ItemRegistry.MINEPAD.get()) {
                renderer = this.minePadRenderer;
            } else {
                if (item != ItemRegistry.LASER_POINTER.get()) {
                    return;
                }

                renderer = this.laserPointerRenderer;
            }

            HumanoidArm handSide = this.mc.player.getMainArm();
            if (ev.getHand() == InteractionHand.OFF_HAND) {
                handSide = handSide.getOpposite();
            }

            if (renderer.render(
                ev.getPoseStack(),
                ev.getItemStack(),
                handSide == HumanoidArm.RIGHT ? 1.0F : -1.0F,
                ev.getSwingProgress(),
                ev.getEquipProgress(),
                ev.getMultiBufferSource(),
                ev.getPackedLight()
            )) {
                ev.setCanceled(true);
            }
        }
    }

    @SubscribeEvent
    public void onWorldUnload(Unload ev) {
        // Integrated servers post a second event for the same dimension on the server thread.
        if (!(ev.getLevel() instanceof Level level) || !level.isClientSide()) return;
        mc.execute(() -> releaseWorld(level));
    }

    public static BlockHitResult raycast(double dist) {
        Minecraft mc = Minecraft.getInstance();
        float partial = mc.getTimer().getGameTimeDeltaPartialTick(false);
        // Match the interpolated eye and look used to draw the current frame.
        Vec3 start = ScreenSpace.eye(mc.player, partial);
        Vec3 lookVec = mc.player.getViewVector(partial);
        Vec3 end = start.add(lookVec.x * dist, lookVec.y * dist, lookVec.z * dist);
        return ScreenSpace.clip(mc.level, new ClipContext(start, end, Block.COLLIDER, Fluid.ANY, mc.player), partial);
    }

    private void updateInventory(NonNullList<ItemStack> inv, ItemStack heldStack, int cnt) {
        for (int i = 0; i < cnt; i++) {
            ItemStack item = (ItemStack)inv.get(i);
            if (ItemRegistry.MINEPAD.isBound() && item.getItem() == ItemRegistry.MINEPAD.get()) {
                CompoundTag tag = ((CustomData)item.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY)).copyTag();
                if (!tag.isEmpty() && tag.contains("PadID")) {
                    this.updatePad(tag.getUUID("PadID"), tag, item == heldStack);
                }
            }
        }
    }

    private void updatePad(UUID id, CompoundTag tag, boolean isSelected) {
        ClientProxy.PadData pd = this.padMap.get(id);
        if (pd != null) {
            pd.isInHotbar = true;
        } else if (isSelected && tag.contains("PadURL")) {
            pd = new ClientProxy.PadData(tag.getString("PadURL"), id);
            this.padMap.put(id, pd);
            this.padList.add(pd);
        }
    }

    public MinePadRenderer getMinePadRenderer() {
        return this.minePadRenderer;
    }

    public ClientProxy.PadData getPadByID(UUID id) {
        return this.padMap.get(id);
    }

    public boolean findScreenFromBrowser(CefBrowser browser, ClientProxy.ScreenSidePair pair) {
        for (ScreenBlockEntity tes : this.screenTracking) {
            for (int i = 0; i < tes.screenCount(); i++) {
                ScreenData scr = tes.getScreen(i);
                if (scr.browser == browser) {
                    pair.tes = tes;
                    pair.side = scr.side;
                    return true;
                }
            }
        }

        return false;
    }

    private static Field findAdvancementToProgressField() {
        Field[] fields = ClientAdvancements.class.getDeclaredFields();
        Optional<Field> result = Arrays.stream(fields).filter(f -> f.getType() == Map.class).findAny();
        if (result.isPresent()) {
            try {
                Field ret = result.get();
                ret.setAccessible(true);
                return ret;
            } catch (Throwable var3) {
                var3.printStackTrace();
            }
        }

        Log.warning("ClientAdvancementManager.advancementToProgress field could not be found");
        return null;
    }

    @Override
    public BlockGetter getWorld(IPayloadContext context) {
        BlockGetter senderLevel = super.getWorld(context);
        return (BlockGetter)(senderLevel == null ? Minecraft.getInstance().level : senderLevel);
    }

    public static void onDrawSelection(net.neoforged.neoforge.client.event.RenderHighlightEvent.Block event) {
        BlockHitResult bhr = event.getTarget();
        BlockState state = Minecraft.getInstance().level.getBlockState(bhr.getBlockPos());
        if (state.getBlock() instanceof ScreenBlock screen) {
            Vector3i vec = new Vector3i(bhr.getBlockPos().getX(), bhr.getBlockPos().getY(), bhr.getBlockPos().getZ());
            BlockSide side = BlockSide.fromInt(bhr.getDirection().ordinal());
            Multiblock.findOrigin(Minecraft.getInstance().level, vec, side, null);
            BlockPos pos = new BlockPos(vec.x, vec.y, vec.z);
            if (Minecraft.getInstance().level.getBlockEntity(pos) instanceof ScreenBlockEntity tes && tes.getScreen(side) != null) {
                event.setCanceled(true);
            }
        }
    }

    @SubscribeEvent
    public void onMouseInput(Pre event) {
        if (net.montoyo.wd.gal.RemoteInput.mouse(mc,event.getButton(),event.getAction())
                || LaserPointerInput.handleButton(mc, event.getButton(), event.getAction())) event.setCanceled(true);
    }

    public class PadData {
        private final Level level = mc.level;
        public CefBrowser view;
        public final UUID id;
        private boolean isInHotbar;
        private long lastURLSent;
        public int activeCursor;

        private PadData(String url, UUID id) {
            String webUrl;
            try {
                webUrl = ScreenBlockEntity.url(url);
            } catch (IOException var7) {
                throw new RuntimeException(var7);
            }

            this.view = WDBrowser.createBrowser(WebDisplays.applyBlacklist(webUrl), false);
            if (this.view instanceof MCEFBrowser browser) {
                browser.resize((int)WebDisplays.INSTANCE.padResX, (int)WebDisplays.INSTANCE.padResY);
                browser.setCursorChangeListener(cursor -> this.activeCursor = cursor);
            }

            this.isInHotbar = true;
            this.id = id;
        }

        public void updateTime() {
            this.lastURLSent = System.currentTimeMillis();
        }

        public long lastSent() {
            return this.lastURLSent;
        }
    }

    public static final class ScreenSidePair {
        public ScreenBlockEntity tes;
        public BlockSide side;
    }
}
