// SPDX-License-Identifier: LGPL-2.1-or-later
// Added for the WebDisplay-KRKR MCEF library, 2026-12-26. See mcef/CHANGES.md.
// KrkrCraft MCEF, 2026-12-25. SPDX-License-Identifier: LGPL-2.1-or-later
package com.cinemamod.mcef;

import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.regex.Pattern;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Only installer-owned paths directly under the pinned revision, while holding the installer lock. */
final class RuntimeFiles {
    private final Path base;
    private final String platform;
    private final String expected;
    private final Pattern part, stage, previous;

    RuntimeFiles(Path base, String platform, String expected) {
        this.base = base;
        this.platform = platform;
        this.expected = expected;
        String prefix = Pattern.quote(platform) + "-";
        part = Pattern.compile(prefix + "[0-9]{1,20}\\.part");
        stage = Pattern.compile(prefix + "install-[0-9]{1,20}");
        previous = Pattern.compile(prefix + "previous-[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}");
    }

    static void ensureRevision(Path directory, String platform) throws IOException {
        Files.createDirectories(directory);
        if (!Files.isDirectory(directory, NOFOLLOW_LINKS) || Files.isSymbolicLink(directory)
                || !directory.toRealPath().equals(directory.getParent().toRealPath().resolve(MCEFDownloader.revision(platform))))
            throw new IOException("Invalid JCEF revision directory");
    }

    void cleanup(boolean initialized) {
        cleanup(base, initialized);
    }

    void cleanupDownloads(Path directory) {
        cleanup(directory, false);
    }

    private void cleanup(Path directory, boolean initialized) {
        boolean libraries = directory.equals(base);
        try (var children = Files.newDirectoryStream(directory, platform + "-*")) {
            for (Path path : children) {
                String name = path.getFileName().toString();
                try {
                    if (part.matcher(name).matches() && Files.isRegularFile(path, NOFOLLOW_LINKS)) {
                        Files.deleteIfExists(path);
                    } else if (libraries && stage.matcher(name).matches() && realDirectory(path)) {
                        clearStage(path);
                    } else if (libraries && initialized && previous.matcher(name).matches() && realDirectory(path)
                            && ownedBackup(path)) {
                        removeTree(path);
                        MCEF.getLogger().info("Removed obsolete JCEF backup {}", name);
                    }
                } catch (IOException | SecurityException ex) {
                    MCEF.getLogger().warn("Will retry cleanup of {} on the next start ({})", name, ex.getClass().getSimpleName());
                }
            }
        } catch (IOException | DirectoryIteratorException | SecurityException e) {
            MCEF.getLogger().warn("JCEF cleanup postponed ({})", e.getClass().getSimpleName());
        }
    }

    boolean realDirectory(Path path) throws IOException {
        if (!base.equals(path.toAbsolutePath().normalize().getParent())
                || !Files.isDirectory(path, NOFOLLOW_LINKS) || Files.isSymbolicLink(path)) return false;
        var attrs = Files.readAttributes(path, BasicFileAttributes.class, NOFOLLOW_LINKS);
        return !attrs.isOther() && path.toRealPath().equals(base.toRealPath().resolve(path.getFileName()));
    }

    private boolean ownedBackup(Path dir) throws IOException {
        // Previous 158.1 installs have .mcef-installed, but no retirement marker.
        for (String name : new String[]{".mcef-retired", ".mcef-installed"}) {
            Path marker = dir.resolve(name);
            if (Files.isRegularFile(marker, NOFOLLOW_LINKS) && Files.size(marker) == expected.length()
                    && java.util.Arrays.equals(Files.readAllBytes(marker),
                        expected.getBytes(java.nio.charset.StandardCharsets.US_ASCII))) return true;
        }
        return false;
    }

    void clearStage(Path path) throws IOException {
        if (!stage.matcher(path.getFileName().toString()).matches() || !realDirectory(path))
            throw new IOException("Not a JCEF staging directory");
        try (var entries = Files.newDirectoryStream(path)) {
            for (Path p : entries) {
                String name = p.getFileName().toString();
                if (!name.equals(platform) && !name.equals(".hash")) return;
            }
        }
        removeTree(path);
    }

    private void removeTree(Path root) throws IOException {
        if (!realDirectory(root)) throw new IOException("Unsafe JCEF cleanup path");
        Path resolved = root.toRealPath();
        // Do not follow symlinks or junctions. Keep ownership markers until other files are gone.
        Files.walkFileTree(root, new SimpleFileVisitor<>() {
            @Override public FileVisitResult preVisitDirectory(Path path, BasicFileAttributes attrs) throws IOException {
                if (attrs.isOther() || attrs.isSymbolicLink() || !path.toRealPath().startsWith(resolved))
                    throw new IOException("Unexpected directory link");
                return FileVisitResult.CONTINUE;
            }
            @Override public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                if (attrs.isOther() || attrs.isSymbolicLink()) throw new IOException("Unexpected file link");
                if (!file.equals(root.resolve(".mcef-retired")) && !file.equals(root.resolve(".mcef-installed")))
                    Files.delete(file);
                return FileVisitResult.CONTINUE;
            }
            @Override public FileVisitResult postVisitDirectory(Path dir, IOException error) throws IOException {
                if (error != null) throw error;
                if (dir.equals(root)) {
                    Files.deleteIfExists(root.resolve(".mcef-installed"));
                    Files.deleteIfExists(root.resolve(".mcef-retired"));
                }
                Files.delete(dir);
                return FileVisitResult.CONTINUE;
            }
        });
    }
}
