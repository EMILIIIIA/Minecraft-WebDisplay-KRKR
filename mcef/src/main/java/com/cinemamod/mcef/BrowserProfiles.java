// SPDX-License-Identifier: LGPL-2.1-or-later
// Added for the WebDisplay-KRKR MCEF library, 2026-12-26. See mcef/CHANGES.md.
// KrkrCraft MCEF, 2026-12-26. SPDX-License-Identifier: LGPL-2.1-or-later
package com.cinemamod.mcef;

import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Comparator;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Never let the Windows compatibility build downgrade a Chromium 160 profile in place. */
final class BrowserProfiles {
    private BrowserProfiles() {}

    static Path select(Path game) throws IOException {
        Path mods = game.resolve("mods");
        Path primary = mods.resolve("mcef-cache-158");
        Path compat = mods.resolve("mcef-cache-compat158");
        // Keep using the active saves on later upgrades. Never import twice.
        if (Files.exists(compat, NOFOLLOW_LINKS)) {
            if (!directory(compat) || !Files.isRegularFile(compat.resolve(".mcef-imported"), NOFOLLOW_LINKS))
                throw new IOException("Unrecognized compatibility profile " + compat);
            return compat;
        }
        if (!Files.exists(primary, NOFOLLOW_LINKS)) return primary;
        if (!directory(primary)) throw new IOException("Invalid Chromium profile directory");
        Path data = primary.resolve("Default");
        if (Files.exists(data, NOFOLLOW_LINKS) && !directory(data)) throw new IOException("Invalid Default profile");
        if (compatible(data.resolve("Preferences"))) return primary;

        Path stage = Files.createTempDirectory(mods, ".mcef-import-");
        try {
            copyGameStorage(game, data.resolve("IndexedDB"), stage.resolve("Default/IndexedDB"));
            Files.writeString(stage.resolve(".mcef-imported"), "158\n", StandardOpenOption.CREATE_NEW);
            Files.move(stage, compat, StandardCopyOption.ATOMIC_MOVE);
            return compat;
        } finally {
            if (Files.exists(stage, NOFOLLOW_LINKS)) {
                try (var paths = Files.walk(stage)) {
                    for (Path p : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(p);
                }
            }
        }
    }

    private static boolean directory(Path path) throws IOException {
        var attr = Files.readAttributes(path, BasicFileAttributes.class, NOFOLLOW_LINKS);
        return attr.isDirectory() && !attr.isOther() && !attr.isSymbolicLink();
    }

    private static boolean compatible(Path preferences) throws IOException {
        if (!Files.isRegularFile(preferences, NOFOLLOW_LINKS)) return false;
        try (var reader = Files.newBufferedReader(preferences)) {
            var settings = JsonParser.parseReader(reader).getAsJsonObject();
            var extensions = settings.getAsJsonObject("extensions");
            if (extensions == null || !extensions.has("last_chrome_version")) return false;
            String version = extensions.get("last_chrome_version").getAsString();
            return Integer.parseInt(version.split("\\.", 2)[0]) <= 158;
        } catch (RuntimeException badPreferences) {
            return false;
        }
    }

    private static void copyGameStorage(Path game, Path source, Path target) throws IOException {
        Path portFile = game.resolve("config/webdisplay-krkr/.port");
        if (!Files.isRegularFile(portFile, NOFOLLOW_LINKS) || Files.size(portFile) > 7 ||
                !Files.exists(source, NOFOLLOW_LINKS)) return;
        if (!directory(source)) throw new IOException("Invalid IndexedDB directory");
        String port = Files.readString(portFile).strip();
        if (!port.matches("[0-9]{4,5}") || Integer.parseInt(port) < 1024 || Integer.parseInt(port) > 65535) return;
        // GalWeb persists this loopback origin. Do not bring other sites' login data or caches across.
        String origin = "http_127.0.0.1_" + port + ".indexeddb.";
        Path database = source.resolve(origin + "leveldb");
        if (!Files.exists(database, NOFOLLOW_LINKS)) return;
        if (!directory(database)) throw new IOException("Invalid Gal database");
        Path lock = database.resolve("LOCK");
        try (var channel = Files.exists(lock, NOFOLLOW_LINKS)
                     ? FileChannel.open(lock, StandardOpenOption.READ, NOFOLLOW_LINKS) : null;
             var guard = channel == null ? null : channel.tryLock(0, Long.MAX_VALUE, true)) {
            if (channel != null && guard == null) throw new IOException("Gal database is in use");
            copyTree(database, target.resolve(database.getFileName()));
            Path blobs = source.resolve(origin + "blob");
            if (Files.exists(blobs, NOFOLLOW_LINKS)) copyTree(blobs, target.resolve(blobs.getFileName()));
        }
    }

    private static void copyTree(Path source, Path destination) throws IOException {
        Files.walkFileTree(source, new SimpleFileVisitor<>() {
            @Override public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) throws IOException {
                if (attrs.isOther() || attrs.isSymbolicLink()) throw new IOException("Unexpected IndexedDB link");
                Files.createDirectories(destination.resolve(source.relativize(dir)));
                return FileVisitResult.CONTINUE;
            }
            @Override public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                if (!attrs.isRegularFile() || attrs.isOther()) throw new IOException("Unexpected IndexedDB file");
                if (!file.getFileName().toString().equals("LOCK"))
                    Files.copy(file, destination.resolve(source.relativize(file)), NOFOLLOW_LINKS);
                return FileVisitResult.CONTINUE;
            }
        });
    }
}
