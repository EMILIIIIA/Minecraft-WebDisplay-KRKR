// KrkrCraft MCEF, 2026-12-25. SPDX-License-Identifier: LGPL-2.1-or-later
package com.cinemamod.mcef;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicIntegerArray;

/** Real Windows archive, private test directory, only loopback HTTP. */
public final class RuntimeChecks {
    private static final int BLOCK = 8 * 1024 * 1024;
    private static final String PLATFORM = "windows_amd64";
    private static final String RESOURCE = "/" + MCEFDownloader.revision(PLATFORM) + "/" + MCEFDownloader.archiveName(PLATFORM);
    private final Path fixture;
    private final AtomicInteger requests = new AtomicInteger(), samples = new AtomicInteger(),
            singles = new AtomicInteger(), damaged = new AtomicInteger(), fixed = new AtomicInteger();
    private final AtomicIntegerArray attempts;
    private String origin;

    private RuntimeChecks(Path fixture) throws IOException {
        this.fixture = fixture;
        attempts = new AtomicIntegerArray((int) Math.ceilDiv(Files.size(fixture), BLOCK));
    }

    private static void require(boolean success, String name) {
        if (!success) throw new AssertionError(name);
        System.out.println("PASS " + name);
    }

    private static void shouldFail(MCEFDownloader installer, boolean offline, String expected) throws IOException {
        try {
            installer.prepare(offline);
            throw new AssertionError("Unexpectedly accepted bad installation");
        } catch (IOException ex) {
            require(ex.getMessage().contains(expected), expected);
        }
    }

    private MCEFDownloader installer(String urls) {
        return new MCEFDownloader(urls, MCEFDownloader.COMMIT, MCEFPlatform.WINDOWS_AMD64);
    }

    private void serve(HttpExchange ex) throws IOException {
        try (ex) {
            requests.incrementAndGet();
            String path = ex.getRequestURI().getPath();
            String range = ex.getRequestHeaders().getFirst("Range");
            if (path.equals("/bad" + RESOURCE)) {
                ex.sendResponseHeaders(200, 3);
                ex.getResponseBody().write(new byte[]{1, 2, 3});
                return;
            }
            if (path.equals("/plain" + RESOURCE)) {
                if (range == null) singles.incrementAndGet();
                ex.sendResponseHeaders(200, Files.size(fixture));
                Files.copy(fixture, ex.getResponseBody());
                return;
            }
            boolean fast = path.equals("/fast" + RESOURCE);
            if ((!fast && !path.equals("/slow" + RESOURCE)) || range == null) {
                if (range == null) singles.incrementAndGet();
                ex.sendResponseHeaders(404, -1);
                return;
            }
            String[] values = range.substring(6).split("-");
            long offset = Long.parseLong(values[0]), end = Long.parseLong(values[1]);
            long count = end - offset + 1;
            boolean tamper = false;
            if (range.equals("bytes=0-131071")) {
                samples.incrementAndGet();
                if (!fast) {
                    try { Thread.sleep(550); }
                    catch (InterruptedException e) { Thread.currentThread().interrupt(); return; }
                }
            } else {
                int block = (int) (offset / BLOCK);
                attempts.incrementAndGet(block);
                if (block == 2) {
                    if (fast) {
                        damaged.incrementAndGet();
                        tamper = true;
                    } else fixed.incrementAndGet();
                }
            }
            ex.getResponseHeaders().set("Content-Range", "bytes " + offset + "-" + end + "/" + Files.size(fixture));
            ex.sendResponseHeaders(206, count);
            try (var source = new RandomAccessFile(fixture.toFile(), "r")) {
                byte[] bytes = new byte[128 * 1024];
                source.seek(offset);
                while (count > 0) {
                    int n = (int) Math.min(bytes.length, count);
                    source.readFully(bytes, 0, n);
                    if (tamper) { bytes[0] ^= 1; tamper = false; }
                    ex.getResponseBody().write(bytes, 0, n);
                    count -= n;
                }
            }
        }
    }

    private static void corrupt(Path file) throws IOException {
        try (RandomAccessFile bytes = new RandomAccessFile(file.toFile(), "rw")) {
            int first = bytes.read();
            bytes.seek(0);
            bytes.write(first ^ 1);
        }
    }

    private static long backups(Path revision) throws IOException {
        try (var dirs = Files.list(revision)) {
            return dirs.filter(dir -> dir.getFileName().toString().startsWith(PLATFORM + "-previous-"))
                    .filter(dir -> Files.exists(dir.resolve(".mcef-retired")) ||
                            Files.exists(dir.resolve(".mcef-installed"))).count();
        }
    }

    private static void profileChecks(Path sandbox) throws Exception {
        Path game = Files.createDirectory(sandbox.resolve("profile-test"));
        Path primary = Files.createDirectories(game.resolve("mods/mcef-cache-158/Default"));
        Path prefs = primary.resolve("Preferences");
        Files.writeString(prefs, "{\"extensions\":{\"last_chrome_version\":\"158.0.8127.89\"}}");
        require(BrowserProfiles.select(game).equals(primary.getParent()), "compatible profile kept in place");
        Files.writeString(prefs, "{\"extensions\":{\"last_chrome_version\":\"160.0.8195.85\"}}");
        Files.writeString(Files.createDirectories(game.resolve("config/webdisplay-krkr")).resolve(".port"), "8120");
        String origin = "IndexedDB/http_127.0.0.1_8120.indexeddb.";
        Path db = Files.createDirectories(primary.resolve(origin + "leveldb"));
        Files.writeString(db.resolve("LOCK"), "");
        Files.writeString(db.resolve("test.ldb"), "first");
        Files.writeString(Files.createDirectories(primary.resolve(origin + "blob/1")).resolve("blob"), "second");
        Files.writeString(Files.createDirectories(primary.resolve("IndexedDB/http_127.0.0.1_8121.indexeddb.leveldb"))
                .resolve("other.ldb"), "other");
        Path target = BrowserProfiles.select(game).resolve("Default");
        Path save = target.resolve(origin + "leveldb/test.ldb");
        require(!primary.equals(target) && Files.readString(save).equals("first") &&
                Files.readString(target.resolve(origin + "blob/1/blob")).equals("second") &&
                !Files.exists(target.resolve(origin + "leveldb/LOCK")) &&
                !Files.exists(target.resolve("IndexedDB/http_127.0.0.1_8121.indexeddb.leveldb")),
                "160 profile isolated, only Gal origin, database and blobs imported");
        Files.writeString(save, "progress");
        require(BrowserProfiles.select(game).equals(target.getParent()) && Files.readString(save).equals("progress") &&
                Files.readString(db.resolve("test.ldb")).equals("first"), "relaunch preserves progress and original");
    }

    private void run(Path sandbox) throws Exception {
        profileChecks(sandbox);
        Path libraries = Files.createDirectories(sandbox.resolve("mods/mcef-libraries"));
        Path config = Files.createDirectories(sandbox.resolve("config/mcef"));
        System.setProperty("mcef.libraries.path", libraries.toString());
        System.setProperty("mcef.archives.path", config.toString());
        Path revision = libraries.resolve(MCEFDownloader.revision(PLATFORM));
        Path recovery = config.resolve(MCEFDownloader.revision(PLATFORM));
        Path archive = recovery.resolve(MCEFDownloader.archiveName(PLATFORM));
        Path priorArchive = revision.resolve(MCEFDownloader.archiveName(PLATFORM));
        Path settings = Files.writeString(config.resolve("mcef.properties"), "skip-download=true");
        Path legacy = Files.writeString(libraries.resolve("windows_amd64.tar.gz"), "legacy 116");
        Path browser = Files.createDirectories(sandbox.resolve("mods/mcef-cache-158/Default/IndexedDB")).resolve("save");
        Files.writeString(browser, "save data");

        MCEFDownloader bad = installer(origin + "/bad");
        shouldFail(bad, true, "skip-download=true");
        require(requests.get() == 0, "offline with empty cache makes no request, including probes");
        shouldFail(bad, false, "SHA-256 mismatch");
        for (Path dir : new Path[]{revision, recovery}) {
            try (var list = Files.list(dir)) {
                require(list.noneMatch(path -> path.toString().endsWith(".part") ||
                        path.toString().endsWith(".tar.bz2") || Files.isDirectory(path)),
                        "no damaged publication or partial download in " + dir.getParent().getFileName());
            }
        }
        MCEFDownloader normal = installer(origin + "/slow," + origin + "/fast");
        Path root = normal.prepare(false);
        require(samples.get() == 2 && singles.get() == 0 && damaged.get() == 1 && fixed.get() == 1,
                "faster second mirror selected and damaged range recovered from first");
        for (int i = 0; i < attempts.length(); ++i) {
            if (attempts.get(i) != (i == 2 ? 2 : 1)) throw new AssertionError("unexpected attempts for " + i);
        }
        require(Files.mismatch(archive, fixture) == -1 && Files.exists(root.resolve("libcef.dll")),
                "only one range retried, archive matches original");
        require(root.equals(revision.resolve(PLATFORM)) && !Files.exists(priorArchive)
                && Files.isRegularFile(archive), "fresh archive in config/mcef and extracted runtime in mods");
        int afterInstall = requests.get();
        Path marker = root.resolve(".mcef-installed");
        var markerTime = Files.getLastModifiedTime(marker);
        Files.move(archive, priorArchive);
        Files.writeString(archive, "invalid cached copy");
        normal.prepare(true);
        require(Files.mismatch(archive, fixture) == -1 && !Files.exists(priorArchive)
                && requests.get() == afterInstall && markerTime.equals(Files.getLastModifiedTime(marker)),
                "legacy archive migration repairs broken target without network or extraction");
        Files.copy(archive, priorArchive);
        normal.prepare(true);
        require(!Files.exists(priorArchive) && Files.mismatch(archive, fixture) == -1,
                "existing valid config archive wins and duplicate old copy is removed");
        Files.move(archive, priorArchive);
        Files.createDirectory(archive);
        normal.prepare(true);
        require(Files.isRegularFile(priorArchive) && Files.isDirectory(archive),
                "blocked migration preserves original archive and unexpected target");
        Files.delete(archive);
        normal.downloadJavaCefBuild();
        require(!Files.exists(priorArchive) && Files.mismatch(archive, fixture) == -1
                && requests.get() == afterInstall, "compatibility API retries migration with no download");
        Path configPart = Files.writeString(recovery.resolve(PLATFORM + "-2234.part"), "interrupted");
        Path otherPart = Files.writeString(recovery.resolve("linux_amd64-2234.part"), "unrelated");
        Path noStage = Files.createDirectory(recovery.resolve(PLATFORM + "-install-333"));
        Path part = Files.writeString(revision.resolve(PLATFORM + "-1234.part"), "interrupted");
        Path stage = Files.createDirectory(revision.resolve(PLATFORM + "-install-24567"));
        Files.writeString(Files.createDirectory(stage.resolve(PLATFORM)).resolve("test"), "interrupted");
        Path unexpected = Files.createDirectory(revision.resolve(PLATFORM + "-install-321")).resolve("my-data");
        Files.writeString(unexpected, "retain");
        Path unrelated = Files.writeString(revision.resolve(PLATFORM + "-note.part"), "note");
        Path unknown = Files.createDirectory(revision.resolve(PLATFORM + "-previous-" + UUID.randomUUID()));
        Files.writeString(unknown.resolve("data"), "retain");
        normal.prepare(false);
        normal.prepare(true);
        require(requests.get() == afterInstall && markerTime.equals(Files.getLastModifiedTime(marker)),
                "warm starts with either switch do not download or extract");
        require(!Files.exists(configPart) && !Files.exists(part) && !Files.exists(stage),
                "abandoned downloads removed in both locations and legacy stage removed");
        require(Files.exists(otherPart) && Files.exists(noStage) && Files.readString(settings).equals("skip-download=true"),
                "settings, other platforms and unrelated config directories preserved");
        Path locale = root.resolve("locales/zh-CN.pak");
        long size = Files.size(locale);
        normal.prepareForClient(true);
        try {
            corrupt(locale);
            require(Files.size(locale) == size && !normal.downloadJavaCefChecksum(), "same-size corruption detected");
            shouldFail(installer(origin + "/bad"), true, "in use");
        } finally {
            MCEFDownloader.releaseClient();
        }
        normal.prepare(true);
        require(normal.downloadJavaCefChecksum() && requests.get() == afterInstall && backups(revision) == 1,
                "offline repair keeps backup before native initialization");
        Path previous = Files.createDirectory(revision.resolve(PLATFORM + "-previous-" + UUID.randomUUID()));
        Files.copy(marker, previous.resolve(".mcef-installed"));
        normal.cleanupAfterInit();
        require(backups(revision) == 0 && !Files.exists(previous), "both unmarked and current backup removed after initialization");
        require(Files.exists(unrelated) && Files.exists(unknown.resolve("data")) && Files.exists(unexpected) &&
                Files.readString(legacy).equals("legacy 116") && Files.readString(browser).equals("save data"),
                "unowned data, browser saves and other versions remain intact");

        corrupt(archive);
        if (System.getProperty("os.name").startsWith("Windows")) {
            Files.setAttribute(archive, "dos:readonly", true);
            try {
                require(normal.prepare(false).equals(root) && requests.get() == afterInstall,
                        "read-only bad archive does not block startup or trigger a download");
            } finally {
                if (Files.exists(archive)) Files.setAttribute(archive, "dos:readonly", false);
            }
        }
        normal.prepare(false);
        require(!Files.exists(archive) && requests.get() == afterInstall, "damaged archive removed without refetch on healthy install");
        require(normal.prepare(true).equals(root) && requests.get() == afterInstall, "healthy install needs no archive");
        Files.delete(root.resolve("jcef_helper.exe"));
        Files.writeString(archive, "bad archive");
        shouldFail(normal, true, "skip-download=true");
        require(!Files.exists(archive) && Files.exists(locale) && requests.get() == afterInstall,
                "unusable archive deleted, offline install retained and no network");
        MCEFDownloader plain = installer(origin + "/plain/{revision}/{platform}.tar.bz2");
        plain.prepare(false);
        require(plain.downloadJavaCefChecksum() && singles.get() == 1 && Files.exists(root.resolve("jcef_helper.exe")),
                "non-range custom mirror, full download and missing-file repair");
        plain.cleanupAfterInit();
        require(backups(revision) == 0, "successful cleanup does not accumulate stale backups");
        require(Files.exists(archive) && !Files.exists(priorArchive) && Files.readString(legacy).equals("legacy 116"),
                "subsequent download also leaves mods free of new archives and preserves old 116 files");
    }

    public static void main(String[] args) throws Exception {
        var suite = new RuntimeChecks(Path.of(args[0]).toRealPath());
        Path parent = Files.createDirectories(Path.of("build/runtime-checks")).toRealPath();
        Path sandbox = Files.createTempDirectory(parent, "check-").toRealPath();
        if (!sandbox.getParent().equals(parent)) throw new IOException("Unexpected test directory");
        HttpServer mirror = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            mirror.setExecutor(executor);
            mirror.createContext("/", suite::serve);
            suite.origin = "http://127.0.0.1:" + mirror.getAddress().getPort();
            mirror.start();
            try {
                suite.run(sandbox);
            } finally {
                mirror.stop(0);
            }
        } finally {
            if (!sandbox.toRealPath().getParent().equals(parent)) throw new IOException("Unexpected cleanup path");
            try (var files = Files.walk(sandbox)) {
                for (Path f : files.sorted(Comparator.reverseOrder()).toList()) Files.delete(f);
            }
        }
    }
}
