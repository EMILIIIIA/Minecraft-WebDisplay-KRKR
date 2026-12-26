package net.montoyo.wd.client.audio;

import net.minecraft.client.Minecraft;
import net.minecraft.world.level.storage.LevelResource;
import net.montoyo.wd.entity.ScreenBlockEntity;
import net.montoyo.wd.utilities.browser.WDClientBrowser;
import net.montoyo.wd.utilities.data.BlockSide;
import org.cef.browser.CefBrowser;
import org.cef.browser.CefFrame;
import org.cef.handler.CefLoadHandlerAdapter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.Properties;
import java.util.UUID;

/** All volume changes stay on the client, including for players without edit rights. */
public final class ScreenVolume {
    private ScreenVolume() {}
    private static final Properties values = new Properties();
    private static Path file;
    private static boolean dirty;

    private static String key(ScreenBlockEntity panel, BlockSide side) {
        Minecraft mc = Minecraft.getInstance();
        var server = mc.getCurrentServer();
        var integrated = mc.getSingleplayerServer();
        String world = integrated != null ? "world/" + integrated.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize()
                : "server/" + (server == null ? "" : server.ip);
        String address = world + "/" + panel.getLevel().dimension().location() + "/" + panel.getBlockPos().asLong() + "/" + side;
        return UUID.nameUUIDFromBytes(address.getBytes(StandardCharsets.UTF_8)).toString();
    }

    public static int get(ScreenBlockEntity panel, BlockSide side) {
        if (file == null) {
            file = Minecraft.getInstance().gameDirectory.toPath().resolve("config/webdisplay-krkr/screen-volume.properties");
            if (Files.isRegularFile(file)) {
                try (var input = Files.newInputStream(file)) { values.load(input); }
                catch (IOException | IllegalArgumentException e) {
                    com.mojang.logging.LogUtils.getLogger().warn("Unable to load local screen volumes", e);
                }
            }
        }
        try { return Math.clamp(Integer.parseInt(values.getProperty(key(panel, side), "100")), 0, 100); }
        catch (NumberFormatException ignored) { return 100; }
    }

    public static void set(ScreenBlockEntity panel, BlockSide side, int percent) {
        if (panel.isRemoved() || panel.getLevel() == null) return;
        int level = Math.clamp(percent, 0, 100);
        if (get(panel, side) == level) return;
        String id = key(panel, side);
        if (level == 100) values.remove(id);
        else values.setProperty(id, Integer.toString(level));
        dirty = true;
        apply(panel, side);
    }

    public static void save() {
        if (!dirty) return;
        try {
            Files.createDirectories(file.getParent());
            Path tmp = Files.createTempFile(file.getParent(), "screen-volume-", ".tmp");
            try {
                try (var out = Files.newOutputStream(tmp)) { values.store(out, "Local screen volumes in percent"); }
                try { Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
                catch (AtomicMoveNotSupportedException e) { Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING); }
                dirty = false;
            } finally { Files.deleteIfExists(tmp); }
        } catch (IOException e) {
            com.mojang.logging.LogUtils.getLogger().warn("Unable to save local screen volumes", e);
        }
    }

    public static final CefLoadHandlerAdapter LOAD = new CefLoadHandlerAdapter() {
        @Override public void onLoadEnd(CefBrowser browser, CefFrame frame, int status) {
            if (!(browser instanceof WDClientBrowser view) || frame == null || !frame.isMain()) return;
            Minecraft.getInstance().execute(() -> {
                var panel = view.getBe();
                var side = view.getSide();
                if (panel == null || side == null || panel.isRemoved() || view.isReleased()
                        || panel.getLevel() != Minecraft.getInstance().level) return;
                var screen = panel.getScreen(side);
                if (screen != null && screen.browser == view && (view.gameInput != null || get(panel, side) != 100)) apply(panel, side);
            });
        }
    };

    private static final String MEDIA = loadMedia();
    private static String loadMedia() {
        try (var input = ScreenVolume.class.getResourceAsStream("/assets/webdisplays/js/screen-volume.js")) {
            if (input != null) return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException ex) {
            com.mojang.logging.LogUtils.getLogger().warn("Missing screen volume adapter", ex);
        }
        return "(level => {})";
    }
    private static void apply(ScreenBlockEntity panel, BlockSide side) {
        var screen = panel.getScreen(side);
        if (screen == null || !(screen.browser instanceof WDClientBrowser view) || view.isReleased()) return;
        int level = get(panel, side);
        String code = view.gameInput != null ? "window.WDStory?.volume("+level+");" : MEDIA+"("+level+");";
        view.executeJavaScript(code, "WebDisplay-Volume", 0);
    }
}
