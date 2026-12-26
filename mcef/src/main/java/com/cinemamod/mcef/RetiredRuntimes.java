// SPDX-License-Identifier: LGPL-2.1-or-later
// Added for the WebDisplay-KRKR MCEF library, 2026-12-26. See mcef/CHANGES.md.
// KrkrCraft MCEF, 2026-12-26. SPDX-License-Identifier: LGPL-2.1-or-later
package com.cinemamod.mcef;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.InputStream;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.HexFormat;
import java.util.Properties;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardOpenOption.*;

/** Retire only explicitly superseded builds after the replacement has initialized.
 * No scans of the instance, game library, profiles or arbitrary commit-like folders. */
final class RetiredRuntimes {
    private final String platform;
    private final Path libraries, archives;

    RetiredRuntimes(String platform, Path libraries, Path archives) {
        this.platform = platform;
        this.libraries = libraries;
        this.archives = archives;
    }

    void cleanup(Properties pins) {
        String prefix = "retired." + platform + ".";
        for (String key : pins.stringPropertyNames()) {
            if (!key.startsWith(prefix)) continue;
            String revision = key.substring(prefix.length());
            if (revision.equals(MCEFDownloader.revision(platform)) ||
                    !revision.matches("[a-f0-9]{40}|cef-[0-9.-]+-jcef-[a-f0-9]+")) continue;
            try {
                retire(revision, pins.getProperty(key).split(","));
            } catch (IOException | RuntimeException ex) {
                deferred(revision, ex);
            }
        }
        if (platform.equals("windows_amd64")) {
            try {
                cinema116();
            } catch (IOException | RuntimeException ex) {
                deferred("CinemaMod 116", ex);
            }
        }
    }

    private static void deferred(String revision, Exception ex) {
        MCEF.getLogger().warn("MCEF will retry cleanup of {} on next launch ({})",
                revision, ex.getClass().getSimpleName());
    }

    private static boolean directory(Path path) throws IOException {
        return Files.isDirectory(path, NOFOLLOW_LINKS)
                && !Files.readAttributes(path, java.nio.file.attribute.BasicFileAttributes.class, NOFOLLOW_LINKS).isOther()
                && path.toRealPath().equals(path.getParent().toRealPath().resolve(path.getFileName()));
    }

    private static void removeEmpty(Path path) throws IOException {
        if (!directory(path)) return;
        try {
            Files.delete(path);
        } catch (DirectoryNotEmptyException ignored) {
            // Other platforms, custom files, or a new installation may still live here.
        }
    }

    private static void removeKnownArchive(Path path, String expected) throws IOException {
        if (Files.isRegularFile(path, NOFOLLOW_LINKS) && MCEFDownloader.hash(path).equals(expected)) {
            Files.delete(path);
            MCEF.getLogger().info("Removed old Chromium archive {}", path);
        }
    }

    private void retire(String revision, String[] info) throws IOException {
        Path base = libraries.resolve(revision), cache = archives.resolve(revision);
        boolean hasCache = directory(cache);
        if (!directory(base)) {
            if (!hasCache || Files.exists(base, NOFOLLOW_LINKS)) return;
            // Serialize even an archive-only cleanup with installers of the previous release.
            Files.createDirectory(base);
            if (!directory(base)) return;
        }
        Path installer = base.resolve(platform + ".lock"), use = base.resolve(platform + ".use.lock");
        try (var installChannel = FileChannel.open(installer, CREATE, WRITE, NOFOLLOW_LINKS);
             var installLock = installChannel.tryLock()) {
            if (installLock == null) return;
            try (var useChannel = FileChannel.open(use, CREATE, READ, WRITE, NOFOLLOW_LINKS);
                 var useLock = useChannel.tryLock()) {
                if (useLock == null) return;
                RuntimeFiles previous = new RuntimeFiles(base, platform, info[0]);
                Path dir = base.resolve(platform);
                if (previous.realDirectory(dir)) {
                    Path manifest = dir.resolve(".hash");
                    if (Files.isRegularFile(manifest, NOFOLLOW_LINKS) && Files.size(manifest) <= 8L * 1024 * 1024
                            && MCEFDownloader.hash(manifest).equals(info[1])) {
                        JsonObject files = JsonParser.parseString(Files.readString(manifest)).getAsJsonObject();
                        removeListed(dir, files, false);
                        Path marker = dir.resolve(".mcef-installed");
                        if (Files.isRegularFile(marker, NOFOLLOW_LINKS) && Files.size(marker) == 64
                                && Files.readString(marker).equals(info[0])) Files.delete(marker);
                        Files.delete(manifest);
                        removeEmpty(dir);
                        MCEF.getLogger().info("Removed superseded Chromium runtime {}", revision);
                    }
                }
                previous.cleanup(true);
                removeKnownArchive(base.resolve(platform + info[2]), info[0]);
                if (hasCache) {
                    previous.cleanupDownloads(cache);
                    removeKnownArchive(cache.resolve(platform + info[2]), info[0]);
                    if (info.length > 3) removeKnownArchive(cache.resolve(info[3]), info[0]);
                    removeEmpty(cache);
                }
            }
        }
        // Do not remove a lock another installer may have reopened. These empty files
        // have no payload and preserve process coordination on a later downgrade.
    }

    private void removeListed(Path dir, JsonObject files, boolean verifyFiles) throws IOException {
        Path locales = dir.resolve("locales");
        boolean hasLocales = directory(locales);
        for (var item : files.entrySet()) {
            if (!item.getKey().startsWith(platform + "/")) continue;
            String name = item.getKey().substring(platform.length() + 1);
            if (name.startsWith("locales/") && !hasLocales) continue;
            if (!name.matches("(?:locales/)?[A-Za-z0-9_+.-]+") || name.contains("..")) continue;
            Path path = dir.resolve(name);
            if (!Files.isRegularFile(path, NOFOLLOW_LINKS)) continue;
            if (verifyFiles && !MCEFDownloader.hash(path).equals(item.getValue().getAsString())) continue;
            Files.delete(path);
        }
        if (hasLocales) removeEmpty(locales);
    }

    // Original CinemaMod 2.1.6 has neither per-build locks nor an installation marker.
    // Use the exact file digests of CinemaMod/java-cef a78e832f and never delete extra files.
    private void cinema116() throws IOException {
        Path dir = libraries.resolve(platform);
        if (directory(dir)) {
            JsonObject files;
            try (var in = RetiredRuntimes.class.getResourceAsStream("/mcef-runtime/windows_amd64/legacy116.json")) {
                if (in == null) throw new IOException("Missing CinemaMod manifest");
                files = JsonParser.parseString(new String(in.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
            }
            Path dll = dir.resolve("libcef.dll");
            if (Files.exists(dll, NOFOLLOW_LINKS)) {
                if (!Files.isRegularFile(dll, NOFOLLOW_LINKS)
                        || !MCEFDownloader.hash(dll).equals(files.get(platform + "/libcef.dll").getAsString())) return;
                // On Windows an in-use DLL cannot be deleted. Stop before touching its other files.
                Files.delete(dll);
            }
            removeListed(dir, files, true);
            removeEmpty(dir);
        }
        Path tar = libraries.resolve(platform + ".tar.gz");
        if (Files.isRegularFile(tar, NOFOLLOW_LINKS)) {
            // Also identify interrupted 116 downloads via the published archive's first 4 KiB.
            String prefix;
            try (InputStream in = Files.newInputStream(tar, NOFOLLOW_LINKS)) {
                prefix = HexFormat.of().formatHex(MCEFDownloader.sha256().digest(in.readNBytes(4096)));
            }
            if (prefix.equals("67013fc09bfeeafc3421c327b398ac58f44126ad8b47ebc7ffdf429e83914daa")
                    && Files.size(tar) <= 124309275L) Files.delete(tar);
        }
        for (String suffix : new String[]{".sha256", ".sha256.temp"}) {
            Path checksum = libraries.resolve(tar.getFileName() + suffix);
            if (!Files.isRegularFile(checksum, NOFOLLOW_LINKS) || Files.size(checksum) > 2048) continue;
            String text = Files.readString(checksum, StandardCharsets.ISO_8859_1).toLowerCase(java.util.Locale.ROOT);
            if (text.contains("e98c385542620f31a594d6fc3c38ed6bca8a547e24ced982a1339bb3333668be")
                    || text.contains("18a218ad4ada623035fa462d814e253e48752076271ad6363af9b45bf4b619f7"))
                Files.delete(checksum);
        }
    }
}
