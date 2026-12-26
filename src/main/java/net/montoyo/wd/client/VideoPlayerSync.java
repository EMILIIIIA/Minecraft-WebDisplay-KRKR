package net.montoyo.wd.client;

import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import net.minecraft.client.Minecraft;
import net.montoyo.wd.config.CommonConfig;
import net.montoyo.wd.controls.builtin.VideoSyncControl;
import net.montoyo.wd.entity.ScreenBlockEntity;
import net.montoyo.wd.entity.ScreenData;
import net.montoyo.wd.net.WDNetworkRegistry;
import net.montoyo.wd.net.server_bound.C2SMessageScreenCtrl;
import net.montoyo.wd.utilities.VideoType;
import net.montoyo.wd.utilities.browser.WDClientBrowser;

/** All world access and scheduling runs on the Minecraft client thread. */
public final class VideoPlayerSync {
    private static final String PLAYER = readScript();
    private static long sequence;
    private VideoPlayerSync() {}

    private static String readScript() {
        try (var in = VideoPlayerSync.class.getResourceAsStream("/assets/webdisplays/js/video_sync.js")) {
            if (in == null) throw new IllegalStateException("Missing video_sync.js");
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException problem) { throw new IllegalStateException(problem); }
    }

    public static void force(ScreenData screen) {
        if (screen == null || !screen.syncEnabled || screen.browser == null) return;
        screen.forceUntil = VideoSyncControl.now() + 10000L;
        screen.nextProbe = screen.pendingProbe = 0;
    }

    private static boolean follows(ScreenData screen, long now) {
        var player = Minecraft.getInstance().player;
        return player != null && screen.forceUntil <= now && screen.hasMaster(now)
                && !screen.syncMasterUUID.equals(player.getUUID());
    }

    public static void tick(ScreenData screen, long now) {
        if (screen.browser == null || !screen.syncEnabled || screen.nextProbe > now
                || !(screen.browser instanceof WDClientBrowser browser) || browser.isReleased()) return;
        if (screen.pendingProbe != 0 && now - screen.lastProbeAt < 1200) return;
        var media = VideoType.identify(screen.url);
        if (media == null || !screen.syncMedia.equals(media.key()) || screen.syncMedia.startsWith("short:")) return;
        boolean follow = follows(screen, now);
        screen.nextProbe = now + (follow ? 1000 : 450);
        screen.lastProbeAt = now;
        screen.pendingProbe = ++sequence;
        JsonObject cmd = new JsonObject();
        cmd.addProperty("site",media.type().name());
        cmd.addProperty("probe",screen.pendingProbe);
        cmd.addProperty("follow",follow);
        if (follow) {
            cmd.addProperty("time",screen.projectedTime(now));
            cmd.addProperty("paused",screen.syncPaused);
            cmd.addProperty("speed",screen.syncSpeed);
            cmd.addProperty("seek",screen.needsSeek);
            cmd.addProperty("tolerance",CommonConfig.VideoSync.syncToleranceSeconds);
        }
        browser.executeJavaScript(PLAYER + "(" + cmd + ");", "WebDisplays", 0);
    }

    public static void receive(WDClientBrowser source, JsonObject data) {
        Minecraft mc = Minecraft.getInstance();
        ScreenBlockEntity tes = source.getBe();
        if (source.isReleased() || mc.level == null || mc.player == null || mc.getConnection() == null ||
                tes == null || tes.getLevel() != mc.level || tes.isRemoved() || !tes.isLoaded()) return;
        ScreenData screen = tes.getScreen(source.getSide());
        if (screen == null || screen.browser != source || !screen.syncEnabled || screen.pendingProbe == 0
                || !CommonConfig.VideoSync.enabled || data == null) return;
        long now = VideoSyncControl.now();
        try {
            if (!data.has("probe") || !data.get("probe").isJsonPrimitive() || data.get("probe").getAsLong() != screen.pendingProbe) return;
            screen.pendingProbe = 0;
            if (data.has("applied")) {
                if (data.get("applied").getAsBoolean()) screen.needsSeek = false;
                return;
            }
            if (follows(screen, now) || !data.has("time") || !data.has("paused") || !data.has("speed")) return;
            double time = data.get("time").getAsDouble();
            float speed = data.get("speed").getAsFloat();
            boolean paused = data.get("paused").getAsBoolean();
            if (!Double.isFinite(time) || time < 0 || !Float.isFinite(speed) || speed <= 0 || speed > 16) return;
            boolean force = now < screen.forceUntil;
            long elapsed = now - screen.lastSyncSentTime;
            double expected = screen.lastSentPosition + (screen.lastSentPause ? 0.0 : elapsed*screen.lastSentSpeed/1000.0);
            if (!force && screen.lastSyncSentTime != 0 && elapsed < 1500 && paused == screen.lastSentPause
                    && Math.abs(speed - screen.lastSentSpeed) < 0.01 && Math.abs(expected - time) < 0.6) return;
            screen.forceUntil = 0;
            screen.lastSyncSentTime = now;
            screen.lastSentPosition = time;
            screen.lastSentPause = paused;
            screen.lastSentSpeed = speed;
            WDNetworkRegistry.sendToServer(C2SMessageScreenCtrl.videoSync(tes, screen.side, screen.syncMedia, time, paused, speed, force));
        } catch (IllegalStateException | NumberFormatException | UnsupportedOperationException ignored) {
            // Incomplete sample during navigation. The next poll has a different sequence.
        }
    }
}
