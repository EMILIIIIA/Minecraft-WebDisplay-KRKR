// SPDX-License-Identifier: LGPL-2.1-or-later
// Added for the WebDisplay-KRKR MCEF library, 2026-12-26. See mcef/CHANGES.md.
// KrkrCraft MCEF, 2026-12-26. SPDX-License-Identifier: LGPL-2.1-or-later
package com.cinemamod.mcef;

import com.google.gson.JsonParser;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;

/** Combine the pinned CEF minimal distribution with the matching JCEF Java/JNI bridge.
 * The CEF binary exposes stable API 15800, used by both the DLL and the helper. */
final class CefDistribution {
    private CefDistribution() {}

    private static InputStream resource(String platform, String name) throws IOException {
        InputStream input = CefDistribution.class.getResourceAsStream("/mcef-runtime/" + platform + "/" + name);
        if (input == null) throw new IOException("Missing JCEF resource: " + name);
        return input;
    }

    static void extract(Path source, Path stage, String platform, String dist, String manifestSha) throws IOException {
        Path manifest = stage.resolve(".hash");
        try (var in = resource(platform, "manifest.json")) {
            Files.copy(in, manifest);
        }
        if (!MCEFDownloader.hash(manifest).equals(manifestSha))
            throw new IOException("Invalid bundled CEF manifest");
        var remaining = new HashSet<String>();
        try (var reader = Files.newBufferedReader(manifest)) {
            remaining.addAll(JsonParser.parseReader(reader).getAsJsonObject().keySet());
        }
        Path root = Files.createDirectory(stage.resolve(platform));
        for (String name : new String[]{"jcef.dll", "jcef_helper.exe"}) {
            if (!remaining.remove(platform + "/" + name)) throw new IOException("Unexpected JCEF bridge");
            try (var in = resource(platform, name + ".bin")) {
                Files.copy(in, root.resolve(name));
            }
        }
        String prefix = dist + "/";
        // Only the manifest-selected runtime files may reach the installation.
        // In particular, omit C++ development headers, import libraries and bootstrap apps.
        try (var input = new BufferedInputStream(Files.newInputStream(source), 128 * 1024);
             var bz = new BZip2CompressorInputStream(input);
             var tar = new TarArchiveInputStream(bz)) {
            for (var entry = tar.getNextTarEntry(); entry != null; entry = tar.getNextTarEntry()) {
                if (entry.isDirectory()) continue;
                String name = entry.getName();
                if (name.startsWith("./")) name = name.substring(2);
                if (!name.startsWith(prefix) || name.indexOf('\\') >= 0 || name.indexOf(':') >= 0 ||
                        name.contains("../") || entry.isLink() || entry.isSymbolicLink() || !entry.isFile())
                    throw new IOException("Unexpected CEF archive entry: " + name);
                name = name.substring(prefix.length());
                if (name.startsWith("Release/") || name.startsWith("Resources/"))
                    name = name.substring(name.indexOf('/') + 1);
                else if (!name.equals("CREDITS.html") && !name.equals("LICENSE.txt")) continue;
                if (!remaining.remove(platform + "/" + name)) continue;
                Path dest = root.resolve(name).normalize();
                if (!dest.startsWith(root)) throw new IOException("Unsafe CEF file path");
                Files.createDirectories(dest.getParent());
                Files.copy(tar, dest);
            }
        }
        if (!remaining.isEmpty()) throw new IOException("Missing CEF component: " + remaining.iterator().next());
        // MCEFDownloader verifies every file, including JNI and helper, before switching directories.
    }
}
