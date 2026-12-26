// SPDX-License-Identifier: LGPL-2.1-or-later
// Added for the WebDisplay-KRKR MCEF library, 2026-12-26. See mcef/CHANGES.md.
// KrkrCraft MCEF, 2026-12-25. SPDX-License-Identifier: LGPL-2.1-or-later
package com.cinemamod.mcef.internal;

import com.cinemamod.mcef.MCEF;
import com.cinemamod.mcef.MCEFDownloader;
import com.cinemamod.mcef.MCEFPlatform;

/** Work off the render thread. A one-time retry does not alter the user's offline preference. */
public final class RuntimeBootstrap {
    private RuntimeBootstrap() {}
    private static final MCEFDownloadListener status = MCEFDownloadListener.INSTANCE;
    public enum Prompt { NONE, OFFLINE, RETRY }
    private static volatile Prompt prompt = Prompt.NONE;
    private static boolean running;

    public static Prompt prompt() { return prompt; }

    public static synchronized void start(boolean allowOnce) {
        if (running || status.isDone()) return;
        running = true;
        prompt = Prompt.NONE;
        status.setTask("Checking local Chromium files");
        Thread.ofPlatform().daemon().name("MCEF-Runtime").start(() -> {
            Prompt next = Prompt.NONE;
            try {
                var settings = MCEF.getSettings();
                var installer = new MCEFDownloader(settings.getDownloadSources(), MCEF.getJavaCefCommit(),
                        MCEFPlatform.getPlatform());
                var path = installer.prepareForClient(!allowOnce && settings.isSkipDownload());
                System.setProperty("jcef.path", path.toString());
                status.setDone(true);
            } catch (MCEFDownloader.DownloadDisabledException e) {
                next = Prompt.OFFLINE;
                MCEF.getLogger().info("{}", e.getMessage());
            } catch (Exception | LinkageError e) {
                MCEFDownloader.releaseClient();
                next = Prompt.RETRY;
                MCEF.getLogger().error("Could not prepare the JCEF runtime", e);
            } finally {
                synchronized (RuntimeBootstrap.class) {
                    running = false;
                    prompt = next;
                }
            }
        });
    }

    public static void skip() {
        MCEF.getLogger().warn("JCEF startup skipped by the player");
        status.setFailed(true);
        prompt = Prompt.NONE;
    }
}
