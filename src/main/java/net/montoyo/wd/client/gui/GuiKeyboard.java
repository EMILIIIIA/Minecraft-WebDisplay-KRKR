/*
 * Copyright (C) 2019 BARBOTIN Nicolas
 */

// Recovered for KrkrCraft from the installed WebDisplays REMASTER 2.1.0 (MIT).
package net.montoyo.wd.client.gui;

import com.cinemamod.mcef.MCEFBrowser;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.montoyo.wd.WebDisplays;
import net.montoyo.wd.client.gui.camera.KeyboardCamera;
import net.montoyo.wd.client.gui.controls.Button;
import net.montoyo.wd.client.gui.controls.Control;
import net.montoyo.wd.client.gui.controls.Label;
import net.montoyo.wd.client.gui.loading.FillControl;
import net.montoyo.wd.controls.builtin.ClickControl;
import net.montoyo.wd.entity.ScreenBlockEntity;
import net.montoyo.wd.entity.ScreenData;
import net.montoyo.wd.net.WDNetworkRegistry;
import net.montoyo.wd.net.server_bound.C2SMessageScreenCtrl;
import net.montoyo.wd.utilities.Log;
import net.montoyo.wd.utilities.data.BlockSide;
import net.montoyo.wd.utilities.math.Vector2i;
import net.montoyo.wd.utilities.serialization.TypeData;
import net.montoyo.wd.utilities.serialization.Util;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.fml.loading.FMLPaths;
import org.cef.misc.CefCursorType;
import org.lwjgl.glfw.GLFW;

@OnlyIn(Dist.CLIENT)
public class GuiKeyboard extends WDScreen {
    private static final String WARNING_FNAME = "wd_keyboard_warning.txt";
    private ScreenBlockEntity tes;
    private BlockSide side;
    private ScreenData data;
    private final ArrayList<TypeData> evStack = new ArrayList<>();
    private BlockPos kbPos;
    private boolean showWarning = true;
    @FillControl
    private Label lblInfo;
    @FillControl
    private Button btnOk;

    public GuiKeyboard() {
        super(Component.nullToEmpty(null));
    }

    public GuiKeyboard(ScreenBlockEntity tes, BlockSide side, BlockPos kbPos) {
        this();
        this.tes = tes;
        this.side = side;
        this.kbPos = kbPos;
    }

    @Override
    protected void addLoadCustomVariables(Map<String, Double> vars) {
        vars.put("showWarning", this.showWarning ? 1.0 : 0.0);
    }

    @Override
    public void init() {
        super.init();
        if (this.minecraft.getSingleplayerServer() != null && !this.minecraft.getSingleplayerServer().isPublished()) {
            this.showWarning = false;
        } else {
            this.showWarning = !this.hasUserReadWarning();
        }

        this.loadFrom(ResourceLocation.fromNamespaceAndPath("webdisplays", "gui/kb_right.json"));
        if (this.showWarning) {
            int maxLabelW = 0;
            int totalH = 0;

            for (Control ctrl : this.controls) {
                if (ctrl != this.lblInfo && ctrl instanceof Label) {
                    if (ctrl.getWidth() > maxLabelW) {
                        maxLabelW = ctrl.getWidth();
                    }

                    totalH += ctrl.getHeight();
                    ctrl.setPos((this.width - ctrl.getWidth()) / 2, 0);
                }
            }

            this.btnOk.setWidth(maxLabelW);
            this.btnOk.setPos((this.width - maxLabelW) / 2, 0);
            totalH += this.btnOk.getHeight();
            int y = (this.height - totalH) / 2;

            for (Control ctrlx : this.controls) {
                if (ctrlx != this.lblInfo) {
                    ctrlx.setPos(ctrlx.getX(), y);
                    y += ctrlx.getHeight();
                }
            }
        }
        defaultBackground = showWarning;
        syncTicks = 5;
        data = tes == null || side == null ? null : tes.getScreen(side);
        updateCursor();
    }

    private final KeyboardCamera frame = new KeyboardCamera();
    private final boolean[] held = new boolean[2];
    private final Map<Integer, Integer> pressedKeys = new LinkedHashMap<>();
    private int lastCursor = -1;
    private boolean disposed;
    private Vector2i lastMove;

    private boolean live() {
        return minecraft != null && minecraft.level != null && minecraft.getConnection() != null
                && minecraft.getConnection().getConnection().isConnected()
                && tes != null && !tes.isRemoved() && tes.getLevel() == minecraft.level && tes.isLoaded()
                && data != null && tes.getScreen(side) == data && kbPos != null
                && minecraft.level.hasChunkAt(kbPos)
                && minecraft.level.getBlockState(kbPos).getBlock() instanceof net.montoyo.wd.block.KeyboardBlockLeft;
    }

    private boolean interactive() {
        return !disposed && !showWarning && live() && minecraft.screen == this;
    }

    public Vec3 focusPoint() {
        if (!interactive() || data.size == null) return null;
        return KeyboardCamera.center(tes.getBlockPos(), side, data);
    }

    public BlockPos screenOrigin() { return tes.getBlockPos(); }

    public KeyboardCamera frame() { return frame; }

    // ScreenData owns the JCEF callback. Only the render thread may touch the GLFW cursor.
    private void updateCursor() {
        if (!interactive() || !(data.browser instanceof MCEFBrowser browser)) return;
        int id = data.mouseType;
        if (lastCursor == id) return;
        lastCursor = id;
        browser.setCursor(id >= 0 && id < CefCursorType.values().length ? CefCursorType.fromId(id) : CefCursorType.POINTER);
    }

    @Override
    public void removed() {
        if (disposed) return;
        disposed = true;
        try {
            if (live() && !showWarning) {
                for (int button = 0; button < held.length; ++button) release(button);
                pressedKeys.forEach((key, scan) -> evStack.add(new TypeData(TypeData.Action.RELEASE, key, 0, scan)));
                if (!evStack.isEmpty()) requestSync();
            } else {
                evStack.clear();
                abortSync();
            }
            // WDScreen flushes pending text and destroys controls. Run it exactly once,
            // including when the block disappears or another screen replaces this one.
            super.removed();
        } finally {
            if (lastCursor >= 0 && minecraft != null && minecraft.getWindow() != null) {
                long window = minecraft.getWindow().getWindow();
                if (window != 0L) {
                    if (GLFW.glfwGetInputMode(window, GLFW.GLFW_CURSOR) == GLFW.GLFW_CURSOR_HIDDEN)
                        GLFW.glfwSetInputMode(window, GLFW.GLFW_CURSOR, GLFW.GLFW_CURSOR_NORMAL);
                    GLFW.glfwSetCursor(window, 0L);
                }
            }
            pressedKeys.clear();
            data = null;
        }
    }

    @Override
    public void onClose() {
        if (!disposed && minecraft != null && minecraft.screen == this) minecraft.setScreen(null);
    }


    private boolean isSpecialKey(int k) {
        return k == 259
            || k == 258
            || k == 257
            || k == 261
            || k == 265
            || k == 264
            || k == 263
            || k == 262
            || k == 266
            || k == 267
            || k == 268
            || k == 269
            || k == 260
            || k == 256
            || k >= 290 && k <= 314
            || k >= 320 && k <= 336
            || k == 280
            || k == 281
            || k == 282
            || k == 283
            || k == 284;
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (this.quitOnEscape && keyCode == 256) {
            this.onClose();
            return true;
        } else {
            boolean isCtrl = (modifiers & 2) != 0;
            boolean isAlt = (modifiers & 4) != 0;
            if (interactive() && (this.isSpecialKey(keyCode) || isCtrl || isAlt)) {
                pressedKeys.put(keyCode, scanCode);
                this.addKey(new TypeData(TypeData.Action.PRESS, keyCode, modifiers, scanCode));
            }

            return super.keyPressed(keyCode, scanCode, modifiers);
        }
    }

    @Override
    public boolean charTyped(char codePoint, int modifiers) {
        if (codePoint != '\r' && codePoint != '\n') {
            this.addKey(new TypeData(TypeData.Action.TYPE, codePoint, modifiers, 0));
            return super.charTyped(codePoint, modifiers);
        } else {
            return super.charTyped(codePoint, modifiers);
        }
    }

    @Override
    public boolean keyReleased(int keyCode, int scanCode, int modifiers) {
        pressedKeys.remove(keyCode);
        if (keyCode != 256) this.addKey(new TypeData(TypeData.Action.RELEASE, keyCode, modifiers, scanCode));
        return super.keyReleased(keyCode, scanCode, modifiers);
    }

    void addKey(TypeData data) {
        if (!interactive()) return;
        this.evStack.add(data);
        if (!this.evStack.isEmpty() && !this.syncRequested()) {
            this.requestSync();
        }
    }

    @Override
    protected void sync() {
        if (!this.evStack.isEmpty() && live() && !showWarning) {
            var screen=tes.getScreen(side);
            String text=WebDisplays.GSON.toJson(this.evStack);
            if (screen!=null && net.montoyo.wd.gal.GalClient.url(screen)!=null)
                tes.type(side,text,kbPos);
            else WDNetworkRegistry.sendToServer(C2SMessageScreenCtrl.type(tes,side,text,kbPos));
            this.evStack.clear();
        }
    }

    @GuiSubscribe
    public void onClick(Button.ClickEvent ev) {
        if (this.showWarning && ev.getSource() == this.btnOk) {
            this.writeUserAcknowledge();

            for (Control ctrl : this.controls) {
                if (ctrl instanceof Label lbl) {
                    lbl.setVisible(!lbl.isVisible());
                }
            }

            this.btnOk.setDisabled(true);
            this.btnOk.setVisible(false);
            this.showWarning = false;
            this.defaultBackground = false;
            updateCursor();
        }
    }

    private boolean hasUserReadWarning() {
        try {
            File f = new File(FMLPaths.GAMEDIR.get().toString(), "wd_keyboard_warning.txt");
            if (f.exists()) {
                BufferedReader br = new BufferedReader(new FileReader(f));
                String str = br.readLine();
                Util.silentClose(br);
                return str != null && str.trim().equalsIgnoreCase("read");
            }
        } catch (Throwable var4) {
            Log.warningEx("Can't know if user has already read the warning", var4);
        }

        return false;
    }

    private void writeUserAcknowledge() {
        try {
            File f = new File(FMLPaths.GAMEDIR.get().toString(), "wd_keyboard_warning.txt");
            BufferedWriter bw = new BufferedWriter(new FileWriter(f));
            bw.write("read\n");
            Util.silentClose(bw);
        } catch (Throwable var3) {
            Log.warningEx("Can't write that the user read the warning", var3);
        }
    }

    @Override
    public boolean isForBlock(BlockPos bp, BlockSide side) {
        return bp != null && (bp.equals(kbPos) || tes != null && bp.equals(tes.getBlockPos()) && side == this.side);
    }

    private Vector2i hit(double x, double y) {
        if (!interactive() || data.browser == null || width <= 0 || height <= 0) return null;
        return frame.pixel(tes.getBlockPos(), side, data, x / width, y / height);
    }

    private void move(Vector2i pixel) {
        if (pixel == null || lastMove != null && lastMove.x == pixel.x && lastMove.y == pixel.y) return;
        lastMove = pixel;
        tes.handleMouseEvent(side, ClickControl.ControlType.MOVE, pixel, -1);
        WDNetworkRegistry.sendToServer(C2SMessageScreenCtrl.laserMove(tes, side, pixel));
    }

    @Override
    public void mouseMoved(double x, double y) {
        if (showWarning) super.mouseMoved(x, y);
        else move(hit(x, y));
    }

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        if (showWarning) return super.mouseClicked(x, y, button);
        if (button < 0 || button >= held.length || held[button]) return false;
        Vector2i pixel = hit(x, y);
        if (pixel == null) return false;
        held[button] = true;
        lastMove = pixel;
        // WebDisplays uses 1 for primary and 0 for secondary, GLFW uses the reverse.
        int wdButton = 1 - button;
        tes.handleMouseEvent(side, ClickControl.ControlType.DOWN, pixel, wdButton);
        WDNetworkRegistry.sendToServer(C2SMessageScreenCtrl.laserDown(tes, side, pixel, wdButton));
        return true;
    }

    private void release(int button) {
        if (!held[button]) return;
        held[button] = false;
        if (!live()) return;
        int wdButton = 1 - button;
        tes.handleMouseEvent(side, ClickControl.ControlType.UP, null, wdButton);
        WDNetworkRegistry.sendToServer(C2SMessageScreenCtrl.laserUp(tes, side, wdButton));
    }

    @Override
    public boolean mouseReleased(double x, double y, int button) {
        if (showWarning) return super.mouseReleased(x, y, button);
        if (button < 0 || button >= held.length || !held[button]) return false;
        move(hit(x, y));
        release(button);
        return true;
    }

    @Override
    public void tick() {
        if (disposed) return;
        if (!live()) {
            onClose();
            return;
        }
        if (!showWarning) {
            updateCursor();
            var window = minecraft.getWindow();
            if (window.getScreenWidth() > 0 && window.getScreenHeight() > 0) {
                move(hit(minecraft.mouseHandler.xpos() * width / window.getScreenWidth(),
                         minecraft.mouseHandler.ypos() * height / window.getScreenHeight()));
            }
        }
        super.tick();
    }
}
