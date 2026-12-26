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

// Modified by KrkrCraft on 2026-12-26 for JCEF 158, CEF 160 and NeoForge 1.21.1.
package com.cinemamod.mcef;

import com.cinemamod.mcef.internal.MCEFDownloadListener;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;

import java.io.*;
import java.net.URI;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Properties;
import java.util.UUID;
import java.util.zip.GZIPInputStream;
import java.util.Arrays;
import java.nio.charset.StandardCharsets;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardCopyOption.*;
import static java.nio.file.StandardOpenOption.*;

/**
 * KrkrCraft runtime installer. The Java binding, version and native archive hashes
 * are pinned together in this mod. Startup never needs a remote checksum.
 */
public class MCEFDownloader {
    private static final Properties PINS = loadPins();
    static final String COMMIT = PINS.getProperty("commit");
    public static final String CHROMIUM = PINS.getProperty(
            MCEFPlatform.getPlatform().getNormalizedName() + ".chromium", PINS.getProperty("chromium"));

    static String revision(String platform) {
        return PINS.getProperty(platform + ".revision", COMMIT);
    }

    static String archiveName(String platform) {
        return platform + (PINS.containsKey(platform + ".dist") ? ".tar.bz2" : ".tar.gz");
    }

    // The UI always links to the pinned upstream asset, never a server-supplied address
    // or a transient CDN redirect. Keep folder resolution shared with the installer.
    public record ManualDownload(URI release, URI direct, String sourceName, Path target) {
        public Path prepareFolder() throws IOException {
            Path dir = target.getParent();
            RuntimeFiles.ensureRevision(dir, MCEFPlatform.getPlatform().getNormalizedName());
            return dir;
        }
    }

    static String upstreamArchiveName(String platform) {
        String dist = PINS.getProperty(platform + ".dist");
        return dist == null ? null : dist + ".tar.bz2";
    }

    public static ManualDownload manualDownload() {
        String platform = MCEFPlatform.getPlatform().getNormalizedName();
        String page = PINS.getProperty(platform + ".release");
        if (page == null) return null;
        String direct = PINS.getProperty(platform + ".mirrors").split(",", 2)[0];
        return new ManualDownload(URI.create(page), URI.create(direct), upstreamArchiveName(platform),
                RecoveryArchive.location(platform));
    }

    static final String DEFAULT_HOST = PINS.getProperty("host");
    private static final String LEGACY_HOST = "https://mcef-download.cinemamod.com";
    private final String host;
    private final String platform;
    private final String expected;
    private final Path base;
    private final Path installation;
    private final RecoveryArchive archive;
    private final RuntimeFiles files;
    private FileChannel usage;
    private static volatile MCEFDownloader current;
    private final MCEFDownloadListener listener = MCEFDownloadListener.INSTANCE;

    private static Properties loadPins() {
        Properties pins = new Properties();
        try (var input = MCEFDownloader.class.getResourceAsStream("/mcef-runtime.properties")) {
            if (input == null) throw new IOException("Missing mcef-runtime.properties");
            pins.load(input);
            return pins;
        } catch (IOException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    public MCEFDownloader(String host, String javaCefCommitHash, MCEFPlatform platform) {
        if (!COMMIT.equals(javaCefCommitHash))
            throw new IllegalArgumentException("This MCEF build requires JCEF " + COMMIT);
        String mirror = host == null ? "" : host.strip().replaceAll("/+$", "");
        this.host = mirror.isEmpty() || mirror.equals(LEGACY_HOST) || mirror.equals(DEFAULT_HOST)
                ? "auto" : mirror;
        this.platform = platform.getNormalizedName();
        expected = PINS.getProperty(this.platform);
        if (expected == null || !expected.matches("[a-f0-9]{64}"))
            throw new IllegalArgumentException("No pinned JCEF for " + platform);
        base = Path.of(System.getProperty("mcef.libraries.path", "mods/mcef-libraries"))
                .toAbsolutePath().normalize().resolve(revision(this.platform));
        installation = base.resolve(this.platform);
        archive = new RecoveryArchive(base, this.platform, expected);
        files = new RuntimeFiles(base, this.platform, expected);
    }

    private RuntimeMirrors mirrors() { return new RuntimeMirrors(host, platform, PINS); }
    public String getHost() { return host.equals("auto") ? (PINS.containsKey(platform + ".dist") ? mirrors().firstUrl() : DEFAULT_HOST) : host; }
    public String getJavaCefDownloadUrl() { return mirrors().firstUrl(); }
    public String getJavaCefChecksumDownloadUrl() { return getJavaCefDownloadUrl() + (PINS.containsKey(platform + ".dist") ? ".sha256" : "/checksum"); }

    /** Compatibility entry point. Use the pinned local manifest even when offline. */
    public boolean downloadJavaCefChecksum() throws IOException { return installed(installation); }

    private FileChannel installerLock() throws IOException {
        RuntimeFiles.ensureRevision(base, platform);
        return FileChannel.open(base.resolve(platform + ".lock"), CREATE, WRITE, NOFOLLOW_LINKS);
    }

    private FileChannel useChannel() throws IOException {
        return FileChannel.open(base.resolve(platform + ".use.lock"), CREATE, READ, WRITE, NOFOLLOW_LINKS);
    }

    public Path prepare(boolean skipDownload) throws IOException {
        return prepare(skipDownload, false);
    }

    public Path prepareForClient(boolean skipDownload) throws IOException {
        return prepare(skipDownload, true);
    }

    private Path prepare(boolean skipDownload, boolean client) throws IOException {
        synchronized (MCEFDownloader.class) {
            listener.setTask("Checking local Chromium files");
            try (var channel = installerLock(); var lock = channel.lock()) {
                files.cleanup(false);
                boolean ready = installed(installation);
                Path cached = null;
                try {
                    cached = archive.find(files);
                } catch (IOException e) {
                    // A locked optional recovery file must not disable a verified installation.
                    if (!ready) throw e;
                    MCEF.getLogger().warn("JCEF archive check or cleanup postponed ({})", e.getClass().getSimpleName());
                }
                if (ready) {
                    MCEF.getLogger().info("JCEF cache hit (Chromium {}), no network required", CHROMIUM);
                } else {
                    if (cached == null) {
                        if (skipDownload)
                            throw new DownloadDisabledException("Download disabled. Place the verified archive at " + archive.target);
                        mirrors().download(archive.target);
                        cached = archive.target;
                    } else {
                        MCEF.getLogger().info("Restoring Chromium from verified local archive");
                    }
                    installExclusive(cached);
                }
                if (client) {
                    usage = useChannel();
                    try {
                        usage.lock(0, Long.MAX_VALUE, true);
                        current = this;
                    } catch (IOException | RuntimeException e) {
                        usage.close();
                        throw e;
                    }
                }
                listener.setProgress(1.0f);
                return installation;
            }
        }
    }

    public static final class DownloadDisabledException extends IOException {
        DownloadDisabledException(String message) { super("skip-download=true. " + message); }
    }

    private void installExclusive(Path source) throws IOException {
        try (var channel = useChannel(); var lock = channel.tryLock()) {
            if (lock == null) throw new IOException("JCEF is in use by another client. Close it before repair.");
            install(source);
        } catch (java.nio.channels.OverlappingFileLockException e) {
            throw new IOException("JCEF is in use by this client", e);
        }
    }

    // Called only after the new native library has started and reported the expected version.
    static void initialized() {
        var active = current;
        if (active != null) active.cleanupAfterInit();
    }

    void cleanupAfterInit() {
        synchronized (MCEFDownloader.class) {
            try (var channel = installerLock(); var lock = channel.tryLock()) {
                if (lock != null && files.realDirectory(installation)
                        && Files.isRegularFile(installation.resolve(".mcef-installed"), NOFOLLOW_LINKS)
                        && expected.equals(Files.readString(installation.resolve(".mcef-installed")))) {
                    files.cleanup(true);
                    if (current == this) {
                        var old = new RetiredRuntimes(platform, base.getParent(), archive.target.getParent().getParent());
                        Thread.ofPlatform().daemon().name("MCEF-Retire").start(() -> old.cleanup(PINS));
                    }
                }
            } catch (IOException | RuntimeException e) {
                MCEF.getLogger().warn("JCEF cleanup postponed until the next start ({})", e.getClass().getSimpleName());
            }
        }
    }

    public static synchronized void releaseClient() {
        var active = current;
        current = null;
        if (active == null) return;
        try {
            active.usage.close();
        } catch (IOException e) {
            MCEF.getLogger().warn("Could not release JCEF use lock", e);
        }
    }

    public void downloadJavaCefBuild() throws IOException {
        synchronized (MCEFDownloader.class) {
            try (var channel = installerLock(); var lock = channel.lock()) {
                if (archive.find(files) == null) mirrors().download(archive.target);
            }
        }
    }

    public void extractJavaCefBuild(boolean delete) {
        synchronized (MCEFDownloader.class) {
            try (var channel = installerLock(); var lock = channel.lock()) {
                Path cached = archive.find(files);
                if (cached == null) throw new IOException("Missing or corrupt JCEF archive");
                installExclusive(cached);
                if (delete) Files.delete(cached);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    }

    static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    static String hash(Path path) throws IOException {
        MessageDigest digest = sha256();
        try (var input = new BufferedInputStream(Files.newInputStream(path), 128 * 1024);
             var stream = new java.security.DigestInputStream(input, digest)) {
            stream.transferTo(OutputStream.nullOutputStream());
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private boolean installed(Path dir) throws IOException {
        if (dir.equals(installation) && !files.realDirectory(dir)) return false;
        Path manifest = dir.resolve(".hash");
        Path marker = dir.resolve(".mcef-installed");
        if (!Files.isDirectory(dir, NOFOLLOW_LINKS) || !Files.isRegularFile(marker, NOFOLLOW_LINKS)
                || !Files.isRegularFile(manifest, NOFOLLOW_LINKS)) return false;
        if (Files.size(marker) != expected.length()
                || !Arrays.equals(Files.readAllBytes(marker), expected.getBytes(StandardCharsets.US_ASCII))
                || Files.size(manifest) > 8 * 1024 * 1024)
            return false;
        String manifestHash = PINS.getProperty(platform + ".manifest");
        if (manifestHash != null && !manifestHash.equals(hash(manifest))) return false;
        try (var input = Files.newBufferedReader(manifest)) {
            JsonObject files = JsonParser.parseReader(input).getAsJsonObject();
            if (files.size() == 0) return false;
            for (var entry : files.entrySet()) {
                String name = entry.getKey();
                if (!name.startsWith(platform + "/")) return false;
                Path path = dir.resolve(name.substring(platform.length() + 1)).normalize();
                if (!path.startsWith(dir) || !Files.isRegularFile(path, NOFOLLOW_LINKS)
                        || !hash(path).equals(entry.getValue().getAsString())) {
                    MCEF.getLogger().warn("JCEF file missing or corrupt: {}", name);
                    return false;
                }
            }
            return true;
        } catch (com.google.gson.JsonParseException | IllegalStateException | InvalidPathException e) {
            MCEF.getLogger().warn("Unusable JCEF manifest {}", manifest);
            return false;
        }
    }

    /** Extract only a verified archive, check the complete file set, then publish the directory. */
    private void install(Path source) throws IOException {
        listener.setTask("Installing Chromium " + CHROMIUM);
        if (Files.exists(installation, NOFOLLOW_LINKS) && !files.realDirectory(installation))
            throw new IOException("Refusing to replace a linked JCEF directory");
        Path stage = Files.createTempDirectory(base, platform + "-install-");
        Path backup = base.resolve(platform + "-previous-" + UUID.randomUUID());
        try {
            String dist = PINS.getProperty(platform + ".dist");
            if (dist != null) {
                CefDistribution.extract(source, stage, platform, dist, PINS.getProperty(platform + ".manifest"));
            } else try (var file = Files.newInputStream(source);
                 var compressed = new GZIPInputStream(new BufferedInputStream(file), 128 * 1024);
                 var tar = new TarArchiveInputStream(compressed)) {
                TarArchiveEntry entry;
                while ((entry = tar.getNextTarEntry()) != null) {
                    if (entry.isDirectory()) continue;
                    String name = entry.getName().replace('\\', '/');
                    if (!entry.isFile() || entry.isLink() || entry.isSymbolicLink()
                            || !(name.equals(".hash") || name.startsWith(platform + "/")))
                        throw new IOException("Unexpected JCEF archive entry: " + name);
                    Path dest = stage.resolve(name).normalize();
                    if (!dest.startsWith(stage)) throw new IOException("Invalid path: " + name);
                    Files.createDirectories(dest.getParent());
                    Files.copy(tar, dest);
                    if ((entry.getMode() & 0111) != 0 && !MCEFPlatform.getPlatform().isWindows()
                            && !dest.toFile().setExecutable(true, true))
                        throw new IOException("Cannot mark executable: " + name);
                }
            }
            Path ready = stage.resolve(platform);
            Files.move(stage.resolve(".hash"), ready.resolve(".hash"));
            Files.writeString(ready.resolve(".mcef-installed"), expected, CREATE_NEW);
            if (!installed(ready)) throw new IOException("Incomplete JCEF installation");
            boolean replace = Files.exists(installation, NOFOLLOW_LINKS);
            boolean owned = replace && (Files.isRegularFile(installation.resolve(".mcef-installed"), NOFOLLOW_LINKS)
                    || Files.isRegularFile(installation.resolve(".hash"), NOFOLLOW_LINKS));
            if (replace) Files.move(installation, backup, ATOMIC_MOVE);
            try {
                Files.move(ready, installation, ATOMIC_MOVE);
            } catch (IOException e) {
                if (replace) Files.move(backup, installation, ATOMIC_MOVE);
                throw e;
            }
            if (owned) {
                try {
                    Files.writeString(backup.resolve(".mcef-retired"), expected, CREATE_NEW, WRITE, NOFOLLOW_LINKS);
                } catch (IOException ex) {
                    MCEF.getLogger().warn("Could not mark JCEF backup for removal, checking prior marker instead");
                }
                MCEF.getLogger().info("JCEF backup retained pending initialization");
            } else if (replace) {
                MCEF.getLogger().warn("Preserving unrecognized directory {} for manual review", backup.getFileName());
            }
            listener.setProgress(1f);
        } finally {
            try {
                files.clearStage(stage);
            } catch (IOException e) {
                MCEF.getLogger().warn("JCEF staging cleanup postponed");
            }
        }
    }
}
