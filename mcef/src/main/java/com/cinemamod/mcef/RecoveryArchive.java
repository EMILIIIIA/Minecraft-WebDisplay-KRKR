// SPDX-License-Identifier: LGPL-2.1-or-later
// Added for the WebDisplay-KRKR MCEF library, 2026-12-26. See mcef/CHANGES.md.
// KrkrCraft MCEF, 2026-12-25. SPDX-License-Identifier: LGPL-2.1-or-later
package com.cinemamod.mcef;

import java.io.IOException;
import java.nio.file.*;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static java.nio.file.StandardCopyOption.REPLACE_EXISTING;

/** Recovery archives live in config, independent of the extracted libraries and browser profile.
 * All access is serialized by the existing revision/platform installer lock, shared with 158.2. */
final class RecoveryArchive {
    final Path target;
    private final Path previous;
    private final String expected;
    private final String platform;

    RecoveryArchive(Path libraries, String platform, String expected) {
        this.platform = platform;
        this.expected = expected;
        String name = MCEFDownloader.archiveName(platform);
        previous = libraries.resolve(name);
        target = location(platform);
    }

    static Path location(String platform) {
        return Path.of(System.getProperty("mcef.archives.path", "config/mcef"))
                .toAbsolutePath().normalize().resolve(MCEFDownloader.revision(platform))
                .resolve(MCEFDownloader.archiveName(platform));
    }

    private boolean valid(Path path) throws IOException {
        return Files.isRegularFile(path, NOFOLLOW_LINKS) && expected.equals(MCEFDownloader.hash(path));
    }

    /** Return a verified local source, or null if a new download to target is necessary. */
    Path find(RuntimeFiles files) throws IOException {
        Path directory = target.getParent();
        try {
            RuntimeFiles.ensureRevision(directory, platform);
            files.cleanupDownloads(directory);
            if (Files.isSameFile(directory, previous.getParent()))
                throw new IOException("JCEF archives and libraries must have separate directories");
            if (valid(target)) {
                discardPrevious();
                return target;
            }
            if (Files.exists(target, NOFOLLOW_LINKS)) {
                if (!Files.isRegularFile(target, NOFOLLOW_LINKS))
                    throw new IOException("Unexpected JCEF recovery archive path");
                Files.delete(target);
                MCEF.getLogger().warn("Discarded damaged JCEF archive {}", target.getFileName());
            }
        } catch (IOException problem) {
            if (!valid(previous)) throw problem;
            MCEF.getLogger().warn("Cannot use the recovery directory yet, keeping verified legacy archive");
            return previous;
        }
        // Accept only the exact upstream filename for this version. Never remove a user's
        // unverified file, which may still be downloading in another application.
        String upstream = MCEFDownloader.upstreamArchiveName(platform);
        if (upstream != null) {
            Path manual = directory.resolve(upstream);
            if (Files.isRegularFile(manual, NOFOLLOW_LINKS)) {
                try {
                    if (valid(manual)) {
                        Files.move(manual, target);
                        MCEF.getLogger().info("Using verified manual Chromium archive {}", target.getFileName());
                        return target;
                    }
                    MCEF.getLogger().warn("Incomplete or mismatched manual Chromium archive, leaving it untouched");
                } catch (IOException busy) {
                    MCEF.getLogger().warn("Could not import manual Chromium archive ({})", busy.getClass().getSimpleName());
                }
            }
        }
        if (!Files.isRegularFile(previous, NOFOLLOW_LINKS)) return null;
        if (!valid(previous)) {
            MCEF.getLogger().warn("Discarding damaged legacy JCEF archive {}", previous.getFileName());
            discardPrevious();
            return null;
        }

        try {
            try {
                Files.move(previous, target, ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException crossDevice) {
                // A launcher may put config and mods on separate volumes.
                Path tmp = Files.createTempFile(directory, platform + "-", ".part");
                try {
                    Files.copy(previous, tmp, REPLACE_EXISTING);
                    if (!valid(tmp)) throw new IOException("Invalid recovery archive after copy");
                    Files.move(tmp, target, ATOMIC_MOVE);
                } finally {
                    Files.deleteIfExists(tmp);
                }
                discardPrevious();
            }
            MCEF.getLogger().info("Migrated verified JCEF archive to {}", target);
            return target;
        } catch (IOException problem) {
            // No network access just because a verified file is locked or the destination is full.
            if (!Files.isRegularFile(previous, NOFOLLOW_LINKS)) throw problem;
            MCEF.getLogger().warn("JCEF archive migration deferred ({})", problem.getClass().getSimpleName());
            return previous;
        }
    }

    private void discardPrevious() {
        try {
            if (Files.isRegularFile(previous, NOFOLLOW_LINKS)) Files.deleteIfExists(previous);
        } catch (IOException problem) {
            MCEF.getLogger().warn("JCEF legacy archive cleanup postponed ({})", problem.getClass().getSimpleName());
        }
    }
}
