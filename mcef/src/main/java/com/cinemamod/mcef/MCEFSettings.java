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

// Modified by KrkrCraft on 2026-12-25 for JCEF 158 and NeoForge 1.21.1.
package com.cinemamod.mcef;

import net.minecraft.client.Minecraft;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Properties;
import java.util.concurrent.CompletableFuture;

public class MCEFSettings {
    private static final Path PATH = Minecraft.getInstance().gameDirectory
            .toPath()
            .resolve("config")
            .resolve("mcef")
            .resolve("mcef.properties");
    private static int deleteRetries = 0;

    private boolean skipDownload;
    private String downloadMirror;
    private String extraMirrors = "";
    private String userAgent;
    private boolean useCache;

    public MCEFSettings() {
        skipDownload = false;
        downloadMirror = MCEFDownloader.DEFAULT_HOST;
        userAgent = null;
        useCache = true;
    }

    public boolean isSkipDownload() {
        return skipDownload;
    }

    public void setSkipDownload(boolean skipDownload) {
        this.skipDownload = skipDownload;
        saveAsync();
    }

    public String getDownloadMirror() {
        return downloadMirror;
    }

    /** Added sources can use {revision} / {platform} or a full .tar.gz or .tar.bz2 URL. */
    public String getDownloadSources() {
        String primary = downloadMirror;
        if (primary == null || primary.isBlank() || primary.equals(MCEFDownloader.DEFAULT_HOST)
                || primary.equals("https://mcef-download.cinemamod.com")) primary = "auto";
        return extraMirrors.isBlank() ? primary : extraMirrors + "," + primary;
    }

    public void setDownloadMirror(String downloadMirror) {
        this.downloadMirror = downloadMirror;
        saveAsync();
    }

    public String getUserAgent() {
        return userAgent;
    }

    public void setUserAgent(String userAgent) {
        this.userAgent = userAgent;
        saveAsync();
    }

    public boolean isUsingCache() {
        return useCache;
    }

    public void setUseCache(boolean useCache) {
        this.useCache = useCache;
        saveAsync();
    }

    public void saveAsync() {
        CompletableFuture.runAsync(() -> {
            try {
                save();
            } catch (IOException e) {
                e.printStackTrace();
            }
        });
    }

    public void save() throws IOException {
        File file = PATH.toFile();

        file.getParentFile().mkdirs();

        if (!file.exists()) {
            file.createNewFile();
        }

        Properties properties = new Properties();
        properties.setProperty("skip-download", String.valueOf(skipDownload));
        properties.setProperty("download-mirror", String.valueOf(downloadMirror));
        properties.setProperty("download-mirrors", extraMirrors);
        properties.setProperty("user-agent", String.valueOf(userAgent));
        properties.setProperty("use-cache", String.valueOf(useCache));

        try (FileOutputStream output = new FileOutputStream(file)) {
            properties.store(output, null);
        }
    }

    public void load() throws IOException {
        File file = PATH.toFile();

        if (!file.exists()) {
            save();
        }

        Properties properties = new Properties();

        try (FileInputStream input = new FileInputStream(file)) {
            properties.load(input);
        }

        try {
            skipDownload = Boolean.parseBoolean(properties.getProperty("skip-download"));
            downloadMirror = properties.getProperty("download-mirror", MCEFDownloader.DEFAULT_HOST);
            extraMirrors = properties.getProperty("download-mirrors", "").strip();
            userAgent = properties.getProperty("user-agent");
            useCache = Boolean.parseBoolean(properties.getProperty("use-cache", "true"));
        } catch (Exception e) {
            // Delete and re-create the file if there was a parsing error
            if (deleteRetries++ > 20)
                return; // Stop gap
            file.delete();
            save();
        }
    }
}
