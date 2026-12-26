// KrkrCraft MCEF, 2026-12-25. SPDX-License-Identifier: LGPL-2.1-or-later
package com.cinemamod.mcef;

import java.nio.file.Path;

/** Optional online check. Uses the same downloader as the client and supplies the local test fixture. */
public final class FetchRuntime {
    public static void main(String[] args) throws Exception {
        Path dir = Path.of(args[0]).toAbsolutePath().normalize();
        System.setProperty("mcef.libraries.path", dir.resolve("libraries").toString());
        System.setProperty("mcef.archives.path", dir.toString());
        var installer = new MCEFDownloader("auto", MCEF.getJavaCefCommit(), MCEFPlatform.WINDOWS_AMD64);
        installer.downloadJavaCefBuild();
        System.out.println("Verified JCEF test fixture: " + dir.resolve(MCEFDownloader.revision("windows_amd64")).resolve(MCEFDownloader.archiveName("windows_amd64")));
    }
}
