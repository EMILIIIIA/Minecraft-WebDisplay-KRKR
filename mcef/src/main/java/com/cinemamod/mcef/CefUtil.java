// SPDX-License-Identifier: LGPL-2.1-or-later
// Modified for the WebDisplay-KRKR MCEF library, 2026-12-26. See mcef/CHANGES.md.
/*
 *     MCEF (Minecraft Chromium Embedded Framework)
 *     Copyright (C) 2023 CinemaMod Group
 *
 *     This library is free software; you can redistribute it and/or
 *     modify it under the terms of the GNU Lesser General Public
 *     License as published by the Free Software Foundation; either
 *     version 2.1 of the License, or (at your option) any later version.
 *
 *     This library is distributed in the hope that it will be useful,
 *     but WITHOUT ANY WARRANTY; without even the implied warranty of
 *     MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the GNU
 *     Lesser General Public License for more details.
 *
 *     You should have received a copy of the GNU Lesser General Public
 *     License along with this library; if not, write to the Free Software
 *     Foundation, Inc., 51 Franklin Street, Fifth Floor, Boston, MA  02110-1301
 *     USA
 */

// Modified by KrkrCraft on 2026-12-26 for JCEF 158 and NeoForge 1.21.1.
package com.cinemamod.mcef;

import net.minecraft.client.Minecraft;
import org.cef.CefApp;
import org.cef.CefClient;
import org.cef.CefSettings;

import java.nio.file.Path;

/** JCEF 158 uses the render thread for both the CEF message loop and shutdown. */
final class CefUtil {
    private CefUtil() {}
    private static boolean init;
    private static CefApp cefAppInstance;
    private static CefClient cefClientInstance;

    static boolean init() {
        if (init) return true;
        MCEFSettings settings = MCEF.getSettings();
        String[] switches = {
                "--autoplay-policy=no-user-gesture-required",
                "--off-screen-rendering-enabled",
                "--no-first-run"
        };
        if (Boolean.getBoolean("mcef.muteAudio")) {
            switches = java.util.Arrays.copyOf(switches, switches.length + 1);
            switches[switches.length - 1] = "--mute-audio";
        }
        Path game = Minecraft.getInstance().gameDirectory.toPath().toAbsolutePath().normalize();
        CefSettings config;
        try {
            config = browserSettings(game, settings.isUsingCache(), settings.getUserAgent());
        } catch (java.io.IOException ex) {
            MCEF.getLogger().error("Cannot prepare the browser profile safely. Close other Minecraft clients and retry.", ex);
            return false;
        }
        if (!CefApp.startup(switches)) return false;
        cefAppInstance = CefApp.getInstance(switches, config);
        cefClientInstance = cefAppInstance.createClient();
        if (CefApp.getState() != CefApp.CefAppState.INITIALIZED) {
            MCEF.getLogger().error("JCEF initialization failed: {}", CefApp.getState());
            return false;
        }
        String version = cefAppInstance.getVersion().getChromeVersion();
        MCEF.getLogger().info("Running Chromium {} using {}", version, System.getProperty("jcef.path"));
        init = true;
        if (!MCEFDownloader.CHROMIUM.equals(version)) {
            MCEF.getLogger().error("Unexpected native Chromium version! Expected {}", MCEFDownloader.CHROMIUM);
            shutdown();
            return false;
        }
        return true;
    }

    static CefSettings browserSettings(Path game, boolean useCache, String agent) throws java.io.IOException {
        // Windows CEF otherwise interprets the host JVM command line. In particular
        // Minecraft's --version makes Chromium print its version and exit before init.
        // The explicit switches above are still supplied by the JCEF app handler.
        Path profile = MCEFPlatform.getPlatform() == MCEFPlatform.WINDOWS_AMD64
                ? BrowserProfiles.select(game) : game.resolve("mods/mcef-cache-158");
        CefSettings config = new CefSettings();
        config.command_line_args_disabled = true;
        config.windowless_rendering_enabled = true;
        config.root_cache_path = profile.toString();
        if (useCache) config.cache_path = profile.resolve("Default").toString();
        config.log_file = game.resolve("logs/mcef-chromium.log").toString();
        config.background_color = config.new ColorType(0, 255, 255, 255);
        if (agent != null && !agent.isBlank() && !"null".equals(agent)) config.user_agent = agent;
        return config;
    }

    static void shutdown() {
        if (!init) return;
        init = false;
        // Calling CefApp.dispose while browsers are closing can re-enter N_Shutdown
        // from OnBeforeClose. Chromium still owns the renderer/worker contexts there.
        // Let the client finish first, then drain the queued native release tasks.
        cefClientInstance.dispose();
        long deadline = System.nanoTime() + 3_000_000_000L;
        long quietSince = 0;
        while (CefApp.getState() == CefApp.CefAppState.INITIALIZED && System.nanoTime() < deadline) {
            cefAppInstance.N_DoMessageLoopWork();
            if (cefAppInstance.hasLiveClients()) quietSince = 0;
            else if (quietSince == 0) quietSince = System.nanoTime();
            else if (System.nanoTime() - quietSince >= 350_000_000L) break;
            java.util.concurrent.locks.LockSupport.parkNanos(2_000_000L);
        }
        if (cefAppInstance.hasLiveClients()) {
            MCEF.getLogger().warn("CEF client still closing at exit, skipping unsafe native shutdown");
        } else {
            cefAppInstance.dispose();
            MCEF.getLogger().info("Chromium shutdown completed, state={}", CefApp.getState());
        }
        cefAppInstance = null;
        cefClientInstance = null;
    }

    static boolean isInit() { return init; }
    static CefApp getCefApp() { return cefAppInstance; }
    static CefClient getCefClient() { return cefClientInstance; }
}
