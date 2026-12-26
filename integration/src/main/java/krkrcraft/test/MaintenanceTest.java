package krkrcraft.test;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.channels.Selector;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.montoyo.wd.client.renderers.LaserPointerRenderer;
import net.montoyo.wd.client.gui.GuiScreenConfig;
import net.montoyo.wd.client.gui.WDScreen;
import net.montoyo.wd.client.gui.camera.KeyboardCamera;
import net.montoyo.wd.client.gui.controls.BasicControl;
import net.montoyo.wd.client.gui.controls.CheckBox;
import net.montoyo.wd.client.gui.controls.TextField;
import net.montoyo.wd.config.ClientConfig;
import net.montoyo.wd.entity.ScreenBlockEntity;
import net.montoyo.wd.entity.ScreenData;
import net.montoyo.wd.client.LaserPointerInput;
import net.montoyo.wd.miniserv.server.Server;
import net.montoyo.wd.registry.ItemRegistry;
import net.montoyo.wd.utilities.data.BlockSide;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.common.NeoForge;

final class MaintenanceTest {
    private static void check(boolean result, String message) {
        if (!result) throw new AssertionError(message);
    }

    static void serverCycles() throws Exception {
        var server = new Server();
        var start = Server.class.getDeclaredMethod("start", InetSocketAddress.class);
        var socketField = Server.class.getDeclaredField("server");
        var selectorField = Server.class.getDeclaredField("selector");
        var threadField = Server.class.getDeclaredField("thread");
        start.setAccessible(true);
        socketField.setAccessible(true);
        selectorField.setAccessible(true);
        threadField.setAccessible(true);
        var address = new InetSocketAddress(InetAddress.getLoopbackAddress(), 0);
        for (int i = 0; i < 24; i++) {
            start.invoke(server, address);
            var listener = (ServerSocketChannel) socketField.get(server);
            var selector = (Selector) selectorField.get(server);
            var worker = (Thread) threadField.get(server);
            check(listener != null && listener.isOpen() && worker.isAlive(), "MiniServ start " + i);
            try {
                start.invoke(server, address);
                check(threadField.get(server) == worker, "duplicate MiniServ worker");
                if (i % 3 != 0) {
                    try (var client = SocketChannel.open(listener.getLocalAddress())) {
                        if (i % 3 == 1) {
                            long deadline = System.nanoTime() + 1_000_000_000L;
                            while (selector.keys().size() < 2 && System.nanoTime() < deadline) Thread.sleep(2);
                            check(selector.keys().size() == 2, "MiniServ did not accept connection");
                        }
                        server.stopServer();
                    }
                }
            } finally {
                server.stopServer();
                server.stopServer();
            }
            check(!worker.isAlive() && !selector.isOpen() && !listener.isOpen() && threadField.get(server) == null,
                    "leaked MiniServ resources " + i);
        }
    }

    static void clientCycles() throws Exception {
        var client = new net.montoyo.wd.miniserv.client.Client();
        var workerField = client.getClass().getDeclaredField("thread");
        var activeField = client.getClass().getDeclaredField("connected");
        var base = net.montoyo.wd.miniserv.AbstractClient.class;
        var channelField = base.getDeclaredField("socket");
        var selectorField = base.getDeclaredField("selector");
        for (var field : new java.lang.reflect.Field[]{workerField, activeField, channelField, selectorField})
            field.setAccessible(true);

        for (int i = 0; i < 16; i++) {
            try (var listener = ServerSocketChannel.open()) {
                listener.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0));
                listener.configureBlocking(false);
                client.start(listener.getLocalAddress());
                Thread worker = (Thread) workerField.get(client);
                check(worker != null, "MiniServ client did not start");
                try {
                    if (i % 2 != 0) {
                        long deadline = System.nanoTime() + 1_000_000_000L;
                        while (!activeField.getBoolean(client) && System.nanoTime() < deadline) Thread.sleep(2);
                        check(activeField.getBoolean(client), "MiniServ client connection");
                        try (var peer = listener.accept()) {
                            var channel = (SocketChannel) channelField.get(client);
                            var selector = (Selector) selectorField.get(client);
                            check(peer != null && channel.isOpen() && selector.isOpen(), "client resources missing");
                            client.stop();
                            check(!selector.isOpen() && !channel.isOpen(), "client socket or selector leaked");
                        }
                    }
                } finally {
                    client.stop();
                    client.stop();
                }
                check(!worker.isAlive() && workerField.get(client) == null && !activeField.getBoolean(client),
                        "MiniServ client did not stop " + i);
            }
        }
    }

    private static final class Probe extends WDScreen {
        int presses, destroyed, flushes;
        double dx, dy;
        TextField field;
        int commits, edits;

        Probe() { super(Component.literal("WD input probe")); }

        @Override protected void init() {
            super.init();
            addControl(new BasicControl() {
                @Override public int getWidth() { return 10; }
                @Override public int getHeight() { return 10; }
                @Override public boolean keyDown(int key, int scan, int modifiers) {
                    presses++;
                    return key == 65;
                }
                @Override public boolean mouseClickMove(double x, double y, int button, double dragX, double dragY) {
                    dx = dragX;
                    dy = dragY;
                    return true;
                }
                @Override public void destroy() { destroyed++; }
            });
            field = addControl(new TextField());
            requestSync();
        }
        @Override public Object actionPerformed(net.montoyo.wd.client.gui.controls.Event event) {
            if (event instanceof TextField.EnterPressedEvent) commits++;
            if (event instanceof TextField.TextChangedEvent) edits++;
            return null;
        }
        @Override protected void sync() { flushes++; }
        @Override public boolean isForBlock(BlockPos pos, BlockSide side) { return false; }
    }

    static void input(Minecraft mc) {
        var probe = new Probe();
        mc.setScreen(probe);
        check(probe.keyPressed(65, 0, 0) && probe.presses == 1 && mc.screen == probe, "consumed key");
        check(!probe.keyPressed(66, 0, 0) && probe.presses == 2, "unhandled key");
        check(probe.mouseDragged(20, 20, 0, 0, 7) && probe.dx == 0 && probe.dy == 7, "vertical drag");
        check(probe.mouseDragged(30, 20, 0, -3, 0) && probe.dx == -3 && probe.dy == 0, "horizontal drag");
        probe.field.focus();
        check(probe.charTyped('ā', 0) && probe.field.getText().equals("ā") && probe.commits == 0,
                "Unicode confused with Enter");
        check(probe.keyPressed(257, 0, 0) && probe.keyPressed(335, 0, 0) && probe.commits == 2, "Enter/keypad Enter");
        check(probe.keyPressed(259, 0, 0) && probe.edits == 2 && probe.field.getText().isEmpty(), "backspace");
        probe.field.disable();
        check(!probe.charTyped('b', 0) && probe.edits == 2 && !probe.field.hasFocus(), "disabled field");
        probe.resize(mc, probe.width, probe.height);
        check(probe.destroyed == 1 && probe.flushes == 0, "resize cleanup");
        var next = new Probe();
        mc.setScreen(next);
        probe.removed();
        check(probe.destroyed == 2 && probe.flushes == 1 && WDScreen.CURRENT_SCREEN == next, "replacement cleanup");
        check(next.keyPressed(256, 0, 0) && mc.screen == null, "Escape");
        check(next.destroyed == 1 && next.flushes == 1 && WDScreen.CURRENT_SCREEN == null, "Escape cleanup");
    }

    static void defaults(Minecraft mc) {
        for (var key : mc.options.keyMappings)
            check(!key.getName().equals("webdisplays.key.toggle_mouse"), "laser key is still registered");
        var item = ItemRegistry.CONFIGURATOR.get();
        var id = net.minecraft.resources.ResourceLocation.parse("webdisplays:screencfg");
        check(net.minecraft.core.registries.BuiltInRegistries.ITEM.get(id) == item, "lost legacy item ID");
        check(new ItemStack(item).is(net.neoforged.neoforge.common.Tags.Items.HIDDEN_FROM_RECIPE_VIEWERS),
                "recipe viewer hide tag");
        check(mc.getSingleplayerServer().getRecipeManager().byKey(id).isEmpty(), "legacy recipe still loaded");
        net.minecraft.world.item.CreativeModeTabs.tryRebuildTabContents(mc.level.enabledFeatures(), true, mc.level.registryAccess());
        var tab = net.montoyo.wd.registry.WDTabs.EXAMPLE_TAB.get();
        check(tab.getDisplayItems().stream().anyMatch(stack -> stack.is(ItemRegistry.LASER_POINTER.get())),
                "creative list not initialized");
        check(tab.getDisplayItems().stream().noneMatch(stack -> stack.is(item)), "legacy creative entry");
        check(net.minecraft.world.item.CreativeModeTabs.searchTab().getDisplayItems().stream().noneMatch(stack -> stack.is(item)),
                "legacy creative search entry");
    }

    static void openSettings(net.minecraft.server.MinecraftServer server, BlockPos wall, int mode) {
        var player = server.getPlayerList().getPlayers().getFirst();
        var main = net.minecraft.world.InteractionHand.MAIN_HAND;
        var off = net.minecraft.world.InteractionHand.OFF_HAND;
        var held = player.getMainHandItem();
        var other = player.getOffhandItem();
        boolean sneak = player.isShiftKeyDown();
        try {
            player.setShiftKeyDown(mode != 2);
            player.setItemInHand(main, mode == 0 ? ItemStack.EMPTY :
                    new ItemStack(mode == 1 ? ItemRegistry.LASER_POINTER.get() : ItemRegistry.CONFIGURATOR.get()));
            player.setItemInHand(off, new ItemStack(net.minecraft.world.item.Items.TORCH));
            BlockPos target = wall.offset(1, 1, 0);
            var hit = new net.minecraft.world.phys.BlockHitResult(net.minecraft.world.phys.Vec3.atCenterOf(target).add(0, 0, .5),
                    net.minecraft.core.Direction.SOUTH, target, false);
            check(player.gameMode.useItemOn(player, server.overworld(), player.getMainHandItem(), main, hit).consumesAction(),
                    "server did not consume settings shortcut " + mode);
        } finally {
            player.setShiftKeyDown(sneak);
            player.setItemInHand(main, held);
            player.setItemInHand(off, other);
        }
    }

    static void confirmPage(Minecraft mc) {
        var gui = (GuiScreenConfig) mc.screen;
        TextField address = gui.getControlByName("tfURL");
        TextField width = gui.getControlByName("tfResX");
        CheckBox ratio = gui.getControlByName("cbLockRatio");
        check(address.hasFocus() && !address.isDisabled(), "URL field did not receive focus");
        address.setText("https://www.bilibili.com/video/BV1TESTONLY9/?p=2");
        CheckBox sync = gui.getControlByName("cbSyncEnabled");
        check(!sync.isDisabled(), "draft video link cannot be configured");
        check(sync.mouseClicked(sync.getX()+1, sync.getY()+1, 0), "sync toggle for draft");
        address.setText("mod://webdisplays/blacklisted.html");
        check(!sync.isChecked(), "discarded draft changed the live screen");
        ratio.setChecked(false);
        check(gui.mouseClicked(width.getX()+4,width.getY()+5,0) && width.hasFocus(), "focus resolution");
        width.clear();
        for (char key : "800".toCharArray()) check(gui.charTyped(key,0), "resolution input " + key);
        net.montoyo.wd.client.gui.controls.Button ok = gui.getControlByName("btnOk");
        check(gui.mouseClicked(ok.getX()+2,ok.getY()+2,0) && mc.screen == null, "combined confirm");
    }

    static int saveSettings(Minecraft mc, ScreenBlockEntity wall, ScreenData data) {
        var config = (GuiScreenConfig) mc.screen;
        TextField url = config.getControlByName("tfURL");
        check(url.getText().equals(data.url) && url.hasFocus() && !url.isDisabled(), "missing URL or wrong focus");
        net.montoyo.wd.client.gui.controls.List friends = config.getControlByName("lstFriends");
        check(friends.getElementCount() == 0, "empty friend list contains a fake entry");
        check(!friends.mouseClicked(friends.getX()+6,friends.getY()+6,0), "empty row consumed the click");
        url.setText("example.invalid/discard-on-escape");
        TextField width = config.getControlByName("tfResX");
        TextField height = config.getControlByName("tfResY");
        String initial = width.getText();
        check(config.mouseClicked(width.getX()+5, width.getY()+6, 0), "select width");
        config.charTyped('A', 0);
        check(width.getText().equals(initial), "resolution validation");
        check(config.keyPressed(258, 0, 0) && height.hasFocus() && !width.hasFocus(), "resolution Tab");
        CheckBox box = config.getControlByName("boxFClick");
        int expected = data.friendRights ^ 2;
        check(box.mouseClicked(box.getX()+1, box.getY()+1, 0), "settings checkbox");
        check(config.keyPressed(256, 0, 0) && mc.screen == null, "settings Escape");
        return expected;
    }

    static void prepareLaser(ScreenData data) {
        ((org.cef.browser.CefBrowser)data.browser).executeJavaScript("""
            (function(){
                let seq=[];
                function collect(e) {
                    seq.push((e.type === 'mousedown' ? 'd' : 'u')+e.button);
                    document.title='wdlaser/'+seq.join(',');
                }
                window.addEventListener('mousedown',collect,true);
                window.addEventListener('mouseup',collect,true);
                window.addEventListener('contextmenu',e=>e.preventDefault(),true);
                document.title='wdlaser/ready';
            })();
            """, "about:blank", 0);
    }

    private static boolean button(int physical, int action) {
        return NeoForge.EVENT_BUS.post(new InputEvent.MouseButton.Pre(physical, action, 0)).isCanceled();
    }

    static void linkClick(Minecraft mc, BlockPos wall, ScreenData data, boolean useLaser) {
        var player=mc.player;
        var previous=player.getMainHandItem();
        var previousHit=mc.hitResult;
        float x=player.getXRot(),y=player.getYRot();
        var point=KeyboardCamera.center(wall,data.side,data);
        var hit=new net.minecraft.world.phys.BlockHitResult(point,net.minecraft.core.Direction.SOUTH,
                wall.offset(2,1,0),false);
        try {
            player.input.shiftKeyDown=false;
            player.getInventory().setItem(player.getInventory().selected,
                    useLaser?new ItemStack(ItemRegistry.LASER_POINTER.get()):ItemStack.EMPTY);
            mc.hitResult=hit;
            player.lookAt(EntityAnchorArgument.Anchor.EYES,net.montoyo.wd.compat.ScreenSpace.world(mc.level,wall,point));
            if(useLaser){
                check(button(0,1)&&LaserPointerInput.isOn(),"laser link press");
                check(button(0,0)&&!LaserPointerInput.isOn(),"laser link release");
            }else {
                mc.gameMode.useItemOn(player,net.minecraft.world.InteractionHand.MAIN_HAND,hit);
            }
        } finally {
            LaserPointerInput.deselect(mc);
            player.getInventory().setItem(player.getInventory().selected,previous);
            mc.hitResult=previousHit;
            player.setXRot(x);
            player.setYRot(y);
        }
    }

    static void laser(Minecraft mc, BlockPos wall, ScreenData data) {
        var player = mc.player;
        var inventory = player.getInventory();
        var previous = player.getMainHandItem();
        var hit = mc.hitResult;
        float x = player.getXRot(), y = player.getYRot();
        boolean swap = ClientConfig.Input.switchButtons;
        boolean sneaking = player.isShiftKeyDown();
        var local = KeyboardCamera.center(wall, data.side, data);
        var center = net.montoyo.wd.compat.ScreenSpace.world(mc.level,wall,local);
        try {
            inventory.setItem(inventory.selected, new ItemStack(ItemRegistry.LASER_POINTER.get()));
            mc.hitResult = new net.minecraft.world.phys.BlockHitResult(local, net.minecraft.core.Direction.SOUTH,
                    wall.offset(1, 1, 0), false);
            check(LaserPointerRenderer.isOn(), "laser did not activate automatically");
            player.input.shiftKeyDown = true;
            check(!button(1, 1) && !LaserPointerInput.isOn(), "laser swallowed Shift + right click");
            player.input.shiftKeyDown = false;
            ClientConfig.Input.switchButtons = false;
            player.lookAt(EntityAnchorArgument.Anchor.EYES, center);
            check(button(0, 1) && LaserPointerInput.isOn(), "primary laser down");
            check(button(0, 1), "repeat laser press");
            player.setXRot(-80);
            ClientConfig.Input.switchButtons = true;
            check(button(0, 0) && !LaserPointerInput.isOn(), "off-target release");
            check(!button(0, 0), "duplicate release");

            player.lookAt(EntityAnchorArgument.Anchor.EYES, center);
            check(button(0, 1) && LaserPointerInput.isOn(), "swapped laser down");
            inventory.setItem(inventory.selected, ItemStack.EMPTY);
            check(!LaserPointerRenderer.isOn(), "beam left on after switching items");
            LaserPointerInput.deselect(mc);
            LaserPointerInput.deselect(mc);
            check(!LaserPointerInput.isOn(), "laser item deselection");

            inventory.setItem(inventory.selected, new ItemStack(ItemRegistry.LASER_POINTER.get()));
            check(button(1, 1) && LaserPointerInput.isOn(), "swapped right down");
            mc.setScreen(new Probe());
            check(button(1, 0) && !LaserPointerInput.isOn(), "release over GUI");
            mc.setScreen(null);
        } finally {
            LaserPointerInput.deselect(mc);
            mc.hitResult = hit;
            inventory.setItem(inventory.selected, previous);
            player.input.shiftKeyDown = sneaking;
            ClientConfig.Input.switchButtons = swap;
            player.setXRot(x);
            player.setYRot(y);
        }
    }
}
