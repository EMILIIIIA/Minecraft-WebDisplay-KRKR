/*
 * Copyright (C) 2018 BARBOTIN Nicolas
 */

// Recovered for KrkrCraft from the installed WebDisplays REMASTER 2.1.0 (MIT).
package net.montoyo.wd.client.gui;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.UUID;
import javax.annotation.Nullable;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.network.chat.CommonComponents;
import net.montoyo.wd.net.server_bound.DeactivateScreen;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.montoyo.wd.WebDisplays;
import net.montoyo.wd.client.gui.controls.Button;
import net.montoyo.wd.client.gui.controls.CheckBox;
import net.montoyo.wd.client.gui.controls.ControlGroup;
import net.montoyo.wd.client.gui.controls.Label;
import net.montoyo.wd.client.gui.controls.List;
import net.montoyo.wd.client.gui.controls.TextField;
import net.montoyo.wd.client.gui.controls.UpgradeGroup;
import net.montoyo.wd.client.gui.loading.FillControl;
import net.montoyo.wd.entity.ScreenBlockEntity;
import net.montoyo.wd.entity.ScreenData;
import net.montoyo.wd.item.WDItem;
import net.montoyo.wd.net.WDNetworkRegistry;
import net.montoyo.wd.net.server_bound.C2SMessageScreenCtrl;
import net.montoyo.wd.utilities.Log;
import net.montoyo.wd.core.ScreenRights;
import net.montoyo.wd.utilities.serialization.Util;
import net.montoyo.wd.utilities.VideoType;
import net.montoyo.wd.utilities.data.BlockSide;
import net.montoyo.wd.utilities.data.Rotation;
import net.montoyo.wd.utilities.math.Vector2i;
import net.montoyo.wd.utilities.serialization.NameUUIDPair;

public class GuiScreenConfig extends WDScreen {
    private final ScreenBlockEntity tes;
    private final BlockSide side;
    private NameUUIDPair owner;
    private NameUUIDPair[] friends;
    private int friendRights;
    private int otherRights;
    private boolean canChangeUrl;
    private String originalUrl;
    private Boolean draftSync;
    @FillControl
    private TextField tfURL;
    @FillControl
    private Button btnYT;
    @FillControl
    private Button btnGal;
    @FillControl
    private Button btnOk;
    @FillControl
    private Button btnClose;
    private boolean canModifyScreen;
    private boolean canLeadSync;
    private Rotation rotation = Rotation.ROT_0;
    private float aspectRatio;
    private boolean waitingAC;
    private int acFailTicks = -1;
    private final ArrayList<NameUUIDPair> acResults = new ArrayList<>();
    private boolean adding;
    @FillControl
    private Label lblOwner;
    @FillControl
    private List lstFriends;
    @FillControl
    private Button btnAdd;
    @FillControl
    private TextField tfFriend;
    @FillControl
    private TextField tfResX;
    @FillControl
    private TextField tfResY;
    @FillControl
    private ControlGroup grpFriends;
    @FillControl
    private ControlGroup grpOthers;
    @FillControl
    private CheckBox boxFSetUrl;
    @FillControl
    private CheckBox boxFClick;
    @FillControl
    private CheckBox boxFFriends;
    @FillControl
    private CheckBox boxFOthers;
    @FillControl
    private CheckBox boxFUpgrades;
    @FillControl
    private CheckBox boxFResolution;
    @FillControl
    private CheckBox boxOSetUrl;
    @FillControl
    private CheckBox boxOClick;
    @FillControl
    private CheckBox boxOUpgrades;
    @FillControl
    private CheckBox boxOResolution;
    @FillControl
    private Button btnSetRes;
    @FillControl
    private UpgradeGroup ugUpgrades;
    @FillControl
    private Button btnChangeRot;
    @FillControl
    private CheckBox cbLockRatio;
    @FillControl
    private Button btnDeactivate;
    @FillControl
    private CheckBox cbSyncEnabled;
    @FillControl
    private Button btnSyncVideo;
    @FillControl
    private Label lblSyncMaster;
    private CheckBox[] friendBoxes;
    private CheckBox[] otherBoxes;

    public GuiScreenConfig(Component component, ScreenBlockEntity tes, BlockSide side, NameUUIDPair[] friends, int fr, int or) {
        super(component);
        this.tes = tes;
        this.side = side;
        this.friends = friends;
        this.friendRights = fr;
        this.otherRights = or;
    }

    @Override
    public void init() {
        String draft = tfURL == null ? null : tfURL.getText();
        super.init();
        this.loadFrom(ResourceLocation.fromNamespaceAndPath("webdisplays", "gui/screencfg.json"));
        this.friendBoxes = new CheckBox[]{this.boxFResolution, this.boxFUpgrades, this.boxFOthers, this.boxFFriends, this.boxFClick, this.boxFSetUrl};
        this.boxFResolution.setUserdata(Integer.valueOf(32));
        this.boxFUpgrades.setUserdata(Integer.valueOf(16));
        this.boxFOthers.setUserdata(Integer.valueOf(8));
        this.boxFFriends.setUserdata(Integer.valueOf(4));
        this.boxFClick.setUserdata(Integer.valueOf(2));
        this.boxFSetUrl.setUserdata(Integer.valueOf(1));
        this.otherBoxes = new CheckBox[]{this.boxOResolution, this.boxOUpgrades, this.boxOClick, this.boxOSetUrl};
        this.boxOResolution.setUserdata(Integer.valueOf(32));
        this.boxOUpgrades.setUserdata(Integer.valueOf(16));
        this.boxOClick.setUserdata(Integer.valueOf(2));
        this.boxOSetUrl.setUserdata(Integer.valueOf(1));
        ScreenData scr = this.tes.getScreen(this.side);
        if (scr != null) {
            if (originalUrl == null) originalUrl = scr.url == null ? "" : scr.url;
            tfURL.setText(draft == null ? originalUrl : draft);
            tfURL.addTextChangeListener((field, before, value) -> {
                field.setTextColor(TextField.DEFAULT_TEXT_COLOR);
                if (!urlChanged() || !VideoType.isSyncEnabledForURL(Util.addProtocol(value.strip()))) draftSync = null;
                updateSyncUI(tes.getScreen(side));
            });
            this.owner = scr.owner;
            this.rotation = scr.rotation;
            this.tfResX.setText(scr.resolution.x + "");
            this.tfResY.setText(scr.resolution.y + "");
            this.aspectRatio = (float)scr.resolution.x / (float)scr.resolution.y;
            this.ugUpgrades.setUpgrades(scr.upgrades);
            controls.add(0, new net.montoyo.wd.client.gui.controls.VolumeSlider(tes, side,
                    btnChangeRot.getX(), btnChangeRot.getY() + btnChangeRot.getHeight() + 2, btnChangeRot.getWidth()));
            this.updateSyncUI(scr);
        }

        if (this.owner == null) {
            this.owner = new NameUUIDPair("???", UUID.randomUUID());
        }

        this.lblOwner.setLabel(this.lblOwner.getLabel() + " " + this.owner.name);

        for (NameUUIDPair f : this.friends) {
            this.lstFriends.addElementRaw(f.name, f);
        }

        this.lstFriends.updateContent();
        this.updateRights(this.friendRights, this.friendRights, this.friendBoxes, true);
        this.updateRights(this.otherRights, this.otherRights, this.otherBoxes, true);
        this.updateMyRights();
        if (canChangeUrl && draft == null) {
            tfURL.focus();
            tfURL.getMcField().setCursorPosition(tfURL.getText().length());
            tfURL.getMcField().setHighlightPos(0);
        }
        this.updateRotationStr();
        Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(WebDisplays.INSTANCE.soundScreenCfg, 1.0F, 1.0F));
    }

    @Override
    protected void addLoadCustomVariables(java.util.Map<String, Double> vars) {
        // Keep the URL and all three columns usable at Minecraft's 320 x 240 minimum.
        int panel = Math.clamp(width - 24, 312, 460);
        int friends = 82 + (panel - 312) / 3;
        int settings = 90 + 2 * ((panel - 312) / 6);
        vars.put("panel", (double) panel);
        vars.put("friendsWidth", (double) friends);
        vars.put("permissionsWidth", (double) (panel - friends - settings - 8));
        vars.put("settingsX", (double) (panel - settings));
        vars.put("settingsWidth", (double) settings);
        vars.put("halfRes", (settings - 4) / 2.0);
    }

    @Override
    public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.renderBackground(graphics, mouseX, mouseY, partialTick);
        int left = Math.max(0, tfURL.getX() - 8);
        int top = Math.max(0, tfURL.getY() - 20);
        graphics.fillGradient(left, top, width - left, height - top, 0xE119202B, 0xE510151D);
        graphics.fill(tfURL.getX(), tfURL.getY() + 24, btnClose.getX() + btnClose.getWidth(),
                tfURL.getY() + 25, 0x60859EB7);
    }

    private boolean urlChanged() {
        return canChangeUrl && !tfURL.getText().isBlank() && !tfURL.getText().strip().equals(originalUrl);
    }

    private void confirm() {
        ScreenData scr = tes.getScreen(side);
        if (scr != null && !tes.isRemoved() && tes.getLevel() == minecraft.level
                && minecraft.getConnection() != null && minecraft.getConnection().getConnection().isConnected()) {
            if (canModifyScreen && !btnSetRes.isDisabled()) clickSetRes();
            if (urlChanged()) {
                String url = Util.addProtocol(tfURL.getText().strip());
                if (url.length() > 32767) {
                    tfURL.setTextColor(0xFFFF5555);
                    return;
                }
                if (!url.equals(scr.url)) WDNetworkRegistry.sendToServer(C2SMessageScreenCtrl.setURL(tes, side, url, null));
                if (draftSync != null && canModifyScreen && draftSync != scr.userSyncEnabled)
                    WDNetworkRegistry.sendToServer(C2SMessageScreenCtrl.syncEnabled(tes, side, draftSync));
            }
        }
        onClose();
    }

    private void confirmDeactivate() {
        ScreenData face = tes.getScreen(side);
        if (face == null || btnDeactivate.isDisabled() || minecraft.getConnection() == null) return;
        String prefix = "webdisplays.gui.screencfg.deactivate.";
        if (!minecraft.getConnection().hasChannel(DeactivateScreen.TYPE)) {
            minecraft.player.displayClientMessage(Component.translatable(prefix + "unsupported"), false);
            return;
        }
        int w = face.size.x, h = face.size.y;
        minecraft.setScreen(new ConfirmScreen(accept -> {
            boolean current = minecraft.level != null && minecraft.level == tes.getLevel() && !tes.isRemoved()
                    && tes.getScreen(side) == face && face.size.x == w && face.size.y == h;
            if (current && accept && minecraft.getConnection() != null)
                WDNetworkRegistry.sendToServer(new DeactivateScreen(tes.getBlockPos(), side, w, h));
            minecraft.setScreen(current && !accept ? this : null);
        }, Component.translatable(prefix + "title"), Component.translatable(prefix + "confirm", w, h),
                Component.translatable(prefix + "ok"), CommonComponents.GUI_CANCEL));
    }

    private void updateRotationStr() {
        String angle = I18n.get("webdisplays.gui.screencfg.rot" + rotation.getAngleAsInt());
        String name = I18n.get("webdisplays.gui.screencfg.rotation");
        btnChangeRot.setLabel(font.plainSubstrByWidth(name,btnChangeRot.getWidth()-font.width(angle)-12)+" "+angle);
    }

    private void updateSyncUI(ScreenData scr) {
        if (scr != null) {
            boolean editingUrl = urlChanged();
            boolean isSupported = VideoType.isSyncEnabledForURL(editingUrl ? Util.addProtocol(tfURL.getText().strip()) : scr.url);
            if (this.cbSyncEnabled != null) {
                this.cbSyncEnabled.setChecked(editingUrl && draftSync != null ? draftSync : scr.userSyncEnabled);
                this.cbSyncEnabled.setDisabled(!canModifyScreen || (!isSupported && !scr.userSyncEnabled));
            }

            if (this.btnSyncVideo != null) {
                this.btnSyncVideo.setDisabled(editingUrl || !canLeadSync || !isSupported || !scr.userSyncEnabled || scr.browser == null);
            }

            if (this.lblSyncMaster != null) {
                if (!editingUrl && isSupported && scr.userSyncEnabled && scr.syncMasterUUID != null) {
                    String masterName = scr.syncMasterUUID.toString().substring(0, 8);
                    if (scr.syncMasterUUID.equals(this.minecraft.player.getUUID())) {
                        masterName = this.minecraft.player.getGameProfile().getName();
                    } else if (this.owner != null && this.owner.uuid.equals(scr.syncMasterUUID)) {
                        masterName = this.owner.name;
                    } else {
                        for (NameUUIDPair f : this.friends) {
                            if (f.uuid.equals(scr.syncMasterUUID)) {
                                masterName = f.name;
                                break;
                            }
                        }
                    }

                    String text = I18n.get("webdisplays.gui.screencfg.syncmaster", masterName);
                    this.lblSyncMaster.setLabel(font.plainSubstrByWidth(text, btnSyncVideo.getWidth()));
                } else {
                    this.lblSyncMaster.setLabel(I18n.get("webdisplays.gui.screencfg.syncmaster.none", new Object[0]));
                }
            }
        }
    }

    private void addFriend(String name) {
        if (!name.isEmpty()) {
            this.requestAutocomplete(name, true);
            this.tfFriend.setDisabled(true);
            this.adding = true;
            this.waitingAC = true;
        }
    }

    private void clickSetRes() {
        ScreenData scr = this.tes.getScreen(this.side);
        if (scr != null) {
            try {
                int x = Integer.parseInt(this.tfResX.getText());
                int y = Integer.parseInt(this.tfResY.getText());
                if (x < 1 || y < 1) {
                    throw new NumberFormatException();
                }

                if (x != scr.resolution.x || y != scr.resolution.y) {
                    WDNetworkRegistry.sendToServer(C2SMessageScreenCtrl.resolution(this.tes, this.side, new Vector2i(x, y)));
                }
            } catch (NumberFormatException var4) {
                this.tfResX.setText(scr.resolution.x + "");
                this.tfResY.setText(scr.resolution.y + "");
            }

            this.btnSetRes.setDisabled(true);
        }
    }

    @GuiSubscribe
    public void onClick(Button.ClickEvent ev) {
        if (ev.getSource() == btnGal) {
            minecraft.setScreen(new net.montoyo.wd.gal.GalMenu(this, tes, side));
        } else if (ev.getSource() == btnDeactivate) {
            confirmDeactivate();
        } else if (ev.getSource() == btnOk) {
            confirm();
        } else if (ev.getSource() == btnClose) {
            onClose();
        } else if (ev.getSource() == this.btnAdd && !this.waitingAC) {
            this.addFriend(this.tfFriend.getText().trim());
        } else if (ev.getSource() == this.btnSetRes) {
            this.clickSetRes();
        } else if (ev.getSource() == this.btnChangeRot) {
            Rotation[] rots = Rotation.values();
            WDNetworkRegistry.sendToServer(new C2SMessageScreenCtrl(this.tes, this.side, rots[(this.rotation.ordinal() + 1) % rots.length]));
        } else if (ev.getSource() == this.btnSyncVideo) {
            if (canLeadSync) net.montoyo.wd.client.VideoPlayerSync.force(tes.getScreen(side));
        }
    }

    @GuiSubscribe
    public void onEnterPressed(TextField.EnterPressedEvent ev) {
        if (ev.getSource() == tfURL) {
            confirm();
        } else if (ev.getSource() == this.tfFriend && !this.waitingAC) {
            this.addFriend(ev.getText().trim());
        } else if ((ev.getSource() == this.tfResX || ev.getSource() == this.tfResY) && !this.btnSetRes.isDisabled()) {
            this.clickSetRes();
        }
    }

    @GuiSubscribe
    public void onAutocomplete(TextField.TabPressedEvent ev) {
        if (ev.getSource() != this.tfFriend || this.waitingAC || ev.getBeginning().isEmpty()) {
            if (ev.getSource() == this.tfResX) {
                this.tfResX.setFocused(false);
                this.tfResY.focus();
                this.tfResY.getMcField().setCursorPosition(0);
                this.tfResY.getMcField().setHighlightPos(this.tfResY.getText().length());
            }
        } else if (this.acResults.isEmpty()) {
            this.waitingAC = true;
            this.requestAutocomplete(ev.getBeginning(), false);
        } else {
            NameUUIDPair pair = this.acResults.remove(0);
            this.tfFriend.setText(pair.name);
        }
    }

    @GuiSubscribe
    public void onTextChanged(TextField.TextChangedEvent ev) {
        if (ev.getSource() == this.tfResX || ev.getSource() == this.tfResY) {
            for (int i = 0; i < ev.getNewContent().length(); i++) {
                if (!Character.isDigit(ev.getNewContent().charAt(i))) {
                    ev.getSource().setText(ev.getOldContent());
                    return;
                }
            }

            if (this.cbLockRatio.isChecked()) {
                if (ev.getSource() == this.tfResX) {
                    try {
                        float val = (float)Integer.parseInt(ev.getNewContent());
                        val /= this.aspectRatio;
                        this.tfResY.setText((int)val + "");
                    } catch (NumberFormatException var4) {
                    }
                } else {
                    try {
                        float val = (float)Integer.parseInt(ev.getNewContent());
                        val *= this.aspectRatio;
                        this.tfResX.setText((int)val + "");
                    } catch (NumberFormatException var3) {
                    }
                }
            }

            this.btnSetRes.setDisabled(false);
        }
    }

    @GuiSubscribe
    public void onRemovePlayer(List.EntryClick ev) {
        if (ev.getSource() == this.lstFriends && ev.getUserdata() instanceof NameUUIDPair friend) {
            WDNetworkRegistry.sendToServer(new C2SMessageScreenCtrl(this.tes, this.side, friend, true));
        }
    }

    @GuiSubscribe
    public void onCheckboxChanged(CheckBox.CheckedEvent ev) {
        if (this.isFriendCheckbox(ev.getSource())) {
            int flag = (Integer)ev.getSource().getUserdata();
            if (ev.isChecked()) {
                this.friendRights |= flag;
            } else {
                this.friendRights &= ~flag;
            }

            this.requestSync();
        } else if (this.isOtherCheckbox(ev.getSource())) {
            int flag = (Integer)ev.getSource().getUserdata();
            if (ev.isChecked()) {
                this.otherRights |= flag;
            } else {
                this.otherRights &= ~flag;
            }

            this.requestSync();
        } else if (ev.getSource() == this.cbLockRatio && ev.isChecked()) {
            try {
                int x = Integer.parseInt(this.tfResX.getText());
                int y = Integer.parseInt(this.tfResY.getText());
                this.aspectRatio = (float)x / (float)y;
            } catch (NumberFormatException var4) {
                this.cbLockRatio.setChecked(false);
            }
        } else if (ev.getSource() == this.cbSyncEnabled) {
            ScreenData scr = this.tes.getScreen(this.side);
            if (scr != null) {
                if (canModifyScreen) {
                    if (urlChanged()) draftSync = ev.isChecked();
                    else WDNetworkRegistry.sendToServer(C2SMessageScreenCtrl.syncEnabled(tes, side, ev.isChecked()));
                }
                this.updateSyncUI(scr);
            }
        }
    }

    @GuiSubscribe
    public void onRemoveUpgrade(UpgradeGroup.ClickEvent ev) {
        WDNetworkRegistry.sendToServer(new C2SMessageScreenCtrl(this.tes, this.side, ev.getMouseOverStack()));
    }

    public boolean isFriendCheckbox(CheckBox cb) {
        return Arrays.stream(this.friendBoxes).anyMatch(fb -> cb == fb);
    }

    public boolean isOtherCheckbox(CheckBox cb) {
        return Arrays.stream(this.otherBoxes).anyMatch(ob -> cb == ob);
    }

    public boolean hasFriend(NameUUIDPair f) {
        return Arrays.stream(this.friends).anyMatch(f::equals);
    }

    @Override
    public void onAutocompleteResult(NameUUIDPair[] pairs) {
        this.waitingAC = false;
        if (this.adding) {
            if (!this.hasFriend(pairs[0])) {
                WDNetworkRegistry.sendToServer(new C2SMessageScreenCtrl(this.tes, this.side, pairs[0], false));
            }

            this.tfFriend.setDisabled(false);
            this.tfFriend.clear();
            this.tfFriend.focus();
            this.adding = false;
        } else {
            this.acResults.clear();
            this.acResults.addAll(Arrays.asList(pairs));
            NameUUIDPair pair = this.acResults.remove(0);
            this.tfFriend.setText(pair.name);
        }
    }

    @Override
    public void onAutocompleteFailure() {
        this.waitingAC = false;
        this.acResults.clear();
        this.acFailTicks = 0;
        this.tfFriend.setTextColor(-65536);
        if (this.adding) {
            this.tfFriend.setDisabled(false);
            this.adding = false;
        }
    }

    @Override
    public void tick() {
        super.tick();
        if (this.acFailTicks >= 0 && ++this.acFailTicks >= 10) {
            this.acFailTicks = -1;
            this.tfFriend.setTextColor(14737632);
        }
    }

    public void updateFriends(NameUUIDPair[] friends) {
        boolean diff = false;
        if (friends.length != this.friends.length) {
            diff = true;
        } else {
            for (NameUUIDPair pair : friends) {
                if (!this.hasFriend(pair)) {
                    diff = true;
                    break;
                }
            }
        }

        if (diff) {
            this.friends = friends;
            this.lstFriends.clearRaw();

            for (NameUUIDPair pairx : friends) {
                this.lstFriends.addElementRaw(pairx.name, pairx);
            }

            this.lstFriends.updateContent();
        }
    }

    private int updateRights(int current, int newVal, CheckBox[] boxes, boolean force) {
        if (force || current != newVal) {
            for (CheckBox box : boxes) {
                int flag = (Integer)box.getUserdata();
                box.setChecked((newVal & flag) != 0);
            }

            if (!force) {
                Log.info("Screen check boxes were updated");
                this.abortSync();
            }
        }

        return newVal;
    }

    public void updateFriendRights(int rights) {
        this.friendRights = this.updateRights(this.friendRights, rights, this.friendBoxes, false);
    }

    public void updateOtherRights(int rights) {
        this.otherRights = this.updateRights(this.otherRights, rights, this.otherBoxes, false);
    }

    @Override
    protected void sync() {
        if (tes == null || tes.isRemoved() || tes.getLevel() != minecraft.level || tes.getScreen(side) == null
            || minecraft.getConnection() == null || !minecraft.getConnection().getConnection().isConnected()) return;
        WDNetworkRegistry.sendToServer(new C2SMessageScreenCtrl(this.tes, this.side, this.friendRights, this.otherRights));
    }

    public void updateMyRights() {
        NameUUIDPair me = new NameUUIDPair(this.minecraft.player.getGameProfile());
        boolean clientIsOwner = false;
        int myRights;
        if (me.equals(this.owner)) {
            myRights = 255;
            clientIsOwner = true;
        } else if (this.hasFriend(me)) {
            myRights = this.friendRights;
        } else {
            myRights = this.otherRights;
        }

        canChangeUrl = (myRights & ScreenRights.CHANGE_URL) != 0;
        tfURL.setDisabled(!canChangeUrl);
        btnYT.setDisabled(!canChangeUrl || VideoType.getTypeFromURL(Util.addProtocol(tfURL.getText())) != VideoType.YOUTUBE);
        this.grpFriends.setDisabled(!clientIsOwner);
        boolean flag = (myRights & 4) == 0;
        this.lstFriends.setDisabled(flag);
        this.tfFriend.setDisabled(flag);
        this.btnAdd.setDisabled(flag);
        flag = (myRights & 8) == 0;
        this.grpOthers.setDisabled(flag);
        flag = (myRights & 32) == 0;
        this.tfResX.setDisabled(flag);
        this.tfResY.setDisabled(flag);
        this.btnChangeRot.setDisabled(flag);
        if (flag) {
            this.btnSetRes.setDisabled(true);
        }

        flag = (myRights & 16) == 0;
        this.ugUpgrades.setDisabled(flag);
        btnDeactivate.setDisabled(!clientIsOwner && !minecraft.player.hasPermissions(2));
        canModifyScreen = (myRights & ScreenRights.MODIFY_SCREEN) != 0;
        canLeadSync = (myRights & ScreenRights.INTERACT) != 0;
        updateSyncUI(tes.getScreen(side));
    }

    public void updateResolution(Vector2i res) {
        this.aspectRatio = (float)res.x / (float)res.y;
        this.tfResX.setText(res.x + "");
        this.tfResY.setText(res.y + "");
        this.btnSetRes.setDisabled(true);
    }

    public void updateRotation(Rotation rot) {
        this.rotation = rot;
        this.updateRotationStr();
    }

    public void updateSyncEnabled(boolean enabled) {
        updateSyncUI(tes.getScreen(side));
    }

    @Override
    public boolean isForBlock(BlockPos bp, BlockSide side) {
        return bp.equals(this.tes.getBlockPos()) && side == this.side;
    }

    @Nullable
    @Override
    public String getWikiPageName() {
        ItemStack is = this.ugUpgrades.getMouseOverUpgrade();
        if (is != null) {
            return is.getItem() instanceof WDItem ? ((WDItem)is.getItem()).getWikiName(is) : null;
        } else {
            return "Screen_Configurator";
        }
    }
}
