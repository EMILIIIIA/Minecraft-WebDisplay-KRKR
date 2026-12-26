// KrkrCraft MCEF, 2026-12-25. SPDX-License-Identifier: LGPL-2.1-or-later
package com.cinemamod.mcef;

import org.cef.CefApp;
import java.nio.file.Files;
import java.nio.file.Path;

/** Exercises the real Windows process command line, not only Java's expanded argv. */
public final class LauncherArgumentCheck {
    public static void main(String[] args) throws Exception {
        if (args.length != 2 || !"--version".equals(args[0]))
            throw new AssertionError("Test needs a literal --version argument outside a response file");
        Path game = Path.of(".").toAbsolutePath().normalize();
        Files.createDirectories(game.resolve("logs"));
        String[] switches = {"--mute-audio", "--off-screen-rendering-enabled", "--no-first-run"};
        if (!CefApp.startup(switches)) throw new AssertionError("startup failed");
        var config = CefUtil.browserSettings(game, true, null);
        if (!config.command_line_args_disabled) throw new AssertionError("Host arguments reached Chromium");
        var app = CefApp.getInstance(switches, config);
        var client = app.createClient();
        if (CefApp.getState() != CefApp.CefAppState.INITIALIZED) throw new AssertionError(CefApp.getState());
        String version = app.getVersion().getChromeVersion();
        client.dispose();
        app.dispose();
        long limit = System.nanoTime() + 2_000_000_000L;
        while (CefApp.getState() == CefApp.CefAppState.SHUTTING_DOWN && System.nanoTime() < limit) {
            app.N_DoMessageLoopWork();
            Thread.sleep(2);
        }
        if (CefApp.getState() != CefApp.CefAppState.TERMINATED) throw new AssertionError(CefApp.getState());
        System.out.println("PASS launcher --version, Chromium " + version + ", clean shutdown");
    }
}
