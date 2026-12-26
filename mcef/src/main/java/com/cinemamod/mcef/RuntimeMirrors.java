// SPDX-License-Identifier: LGPL-2.1-or-later
// Added for the WebDisplay-KRKR MCEF library, 2026-12-26. See mcef/CHANGES.md.
// KrkrCraft MCEF, 2026-12-25. SPDX-License-Identifier: LGPL-2.1-or-later
package com.cinemamod.mcef;

import com.cinemamod.mcef.internal.MCEFDownloadListener;

import java.io.*;
import java.net.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/** Select by time to receive a fixed sample of the actual archive, including redirects. */
final class RuntimeMirrors {
    private static final int SAMPLE = 128 * 1024;
    private static final int BLOCK = 8 * 1024 * 1024;
    private static final long LIMIT = 512L * 1024 * 1024;
    private final List<URI> urls;
    private final String platform;
    private final Properties pins;
    private final long size;
    private final MCEFDownloadListener status = MCEFDownloadListener.INSTANCE;

    RuntimeMirrors(String hosts, String platform, Properties pins) {
        this.platform = platform;
        this.pins = pins;
        this.size = Long.parseLong(pins.getProperty(platform + ".size", "-1"));
        Set<URI> unique = new LinkedHashSet<>();
        for (String host : hosts.split("[,;\\s]+")) {
            if (host.isBlank()) continue;
            if (host.equalsIgnoreCase("auto") || host.equals("https://mcef-download.cinemamod.com")) {
                for (String origin : pins.getProperty(platform + ".mirrors", pins.getProperty("mirrors")).split(",")) add(unique, origin);
            } else {
                add(unique, host);
            }
        }
        if (unique.isEmpty()) throw new IllegalArgumentException("No valid JCEF mirror configured");
        urls = List.copyOf(unique);
    }

    private void add(Set<URI> unique, String host) {
        if (unique.size() >= 8) return;
        String value = host.strip().replaceAll("/+$", "");
        boolean distribution = pins.containsKey(platform + ".dist");
        boolean releaseAsset = value.startsWith("https://api.github.com/repos/") && value.contains("/releases/assets/");
        if (!value.contains("{platform}") && !value.endsWith(".tar.gz")
                && !value.endsWith(".tar.bz2") && !releaseAsset)
            value += distribution ? "/{revision}/{platform}.tar.bz2" : "/mcef-cef/{commit}/{platform}";
        try {
            URI uri = URI.create(value.replace("{commit}", pins.getProperty("commit"))
                    .replace("{revision}", pins.getProperty(platform + ".revision", pins.getProperty("commit")))
                    .replace("{platform}", platform));
            if (allowed(uri)) {
                unique.add(uri);
                return;
            }
        } catch (IllegalArgumentException ignored) {}
        MCEF.getLogger().warn("Ignored invalid JCEF mirror. Use an HTTPS URL.");
    }

    private static boolean allowed(URI url) {
        String host = url.getHost();
        return host != null && url.getUserInfo() == null && url.getFragment() == null
                && ("https".equalsIgnoreCase(url.getScheme()) ||
                ("http".equalsIgnoreCase(url.getScheme()) && (host.equals("127.0.0.1") || host.equals("[::1]"))));
    }

    String firstUrl() { return urls.getFirst().toString(); }

    private record Route(URI origin, URI resolved, boolean ranges, long millis, AtomicInteger failures) {
        String label() {
            // The redirected object URL may be signed. Never persist it or include it in a log.
            return origin.getHost() + (origin.getPath().contains("/api/v3/") ? " (v3)" :
                    origin.getPath().contains("/resources/") ? " (resources)" : "");
        }
        long cost() { return millis + 60_000L * failures.get(); }
    }

    private static HttpURLConnection open(URI address, String range, boolean checking) throws IOException {
        for (int redirect = 0; redirect < 5; redirect++) {
            if (!allowed(address)) throw new IOException("Invalid JCEF redirect");
            var connection = (HttpURLConnection) address.toURL().openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(checking ? 4500 : 7500);
            connection.setReadTimeout(checking ? 7500 : 20000);
            connection.setRequestProperty("User-Agent", "KrkrCraft-MCEF/" + MCEFDownloader.CHROMIUM);
            connection.setRequestProperty("Accept-Encoding", "identity");
            if ("api.github.com".equalsIgnoreCase(address.getHost()))
                connection.setRequestProperty("Accept", "application/octet-stream");
            if (range != null) connection.setRequestProperty("Range", range);
            try {
                int code = connection.getResponseCode();
                if (code != 301 && code != 302 && code != 303 && code != 307 && code != 308) return connection;
                String to = connection.getHeaderField("Location");
                if (to == null) throw new IOException("Missing redirect target");
                URI next = address.resolve(to);
                if ("https".equalsIgnoreCase(address.getScheme()) && !"https".equalsIgnoreCase(next.getScheme()))
                    throw new IOException("Refusing non-HTTPS redirect");
                address = next;
            } catch (IOException | IllegalArgumentException e) {
                connection.disconnect();
                throw new IOException("JCEF connection failed (" + e.getClass().getSimpleName() + ")");
            }
            connection.disconnect();
        }
        throw new IOException("Too many JCEF redirects");
    }

    private Route probe(URI url) throws IOException {
        long start = System.nanoTime();
        HttpURLConnection con = open(url, "bytes=0-" + (SAMPLE - 1), true);
        try {
            int code = con.getResponseCode();
            if (code == 405 || code == 416) return new Route(url, url, false, 30_000, new AtomicInteger());
            if (code != 206 && code != 200) throw new IOException("HTTP " + code);
            boolean ranges = code == 206 && size > BLOCK && pins.containsKey(platform + ".chunk.0")
                    && ("bytes 0-" + (SAMPLE - 1) + "/" + size).equals(con.getHeaderField("Content-Range"));
            byte[] bytes;
            try (var input = con.getInputStream()) {
                bytes = input.readNBytes(SAMPLE);
            }
            if (bytes.length != SAMPLE) throw new IOException("Short archive sample");
            boolean header = pins.containsKey(platform + ".dist")
                    ? bytes[0] == 'B' && bytes[1] == 'Z' && bytes[2] == 'h'
                    : bytes[0] == 31 && (bytes[1] & 255) == 139;
            if (!header) throw new IOException("Invalid archive prefix");
            String expected = pins.getProperty(platform + ".sample");
            if (expected != null && !expected.equals(HexFormat.of().formatHex(MCEFDownloader.sha256().digest(bytes))))
                throw new IOException("Wrong JCEF build");
            long ms = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
            Route route = new Route(url, URI.create(con.getURL().toString()), ranges, ms, new AtomicInteger());
            MCEF.getLogger().info("JCEF sample {}: {} ms for 128 KiB, ranges={}", route.label(), ms, ranges);
            return route;
        } finally {
            con.disconnect();
        }
    }

    private List<Route> rank() throws IOException {
        status.setTask("Testing " + urls.size() + " Chromium download routes");
        ExecutorService pool = Executors.newFixedThreadPool(urls.size(),
                Thread.ofPlatform().daemon().name("MCEF-probe-", 0).factory());
        List<Route> results = new ArrayList<>();
        try {
            CompletionService<Route> done = new ExecutorCompletionService<>(pool);
            for (URI url : urls) done.submit(() -> {
                try {
                    return probe(url);
                } catch (Exception e) {
                    MCEF.getLogger().warn("JCEF probe failed on {} ({})", url.getHost(), e.getClass().getSimpleName());
                    return null;
                }
            });
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(14);
            for (int i = 0; i < urls.size(); i++) {
                var result = done.poll(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
                if (result == null) break;
                Route r = result.get();
                if (r != null) {
                    results.add(r);
                    if (r.millis < 30000)
                        deadline = Math.min(deadline, System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(3300));
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("Interrupted testing JCEF mirrors");
        } catch (ExecutionException e) {
            throw new IOException("JCEF probe failed");
        } finally {
            pool.shutdownNow();
        }
        results.sort(Comparator.comparingLong(Route::cost));
        // Some CDNs reject Range probes. Give them a chance only after measured routes fail.
        for (URI url : urls) {
            if (results.stream().noneMatch(r -> r.origin.equals(url)))
                results.add(new Route(url, url, false, 60000, new AtomicInteger()));
        }
        return results;
    }

    void download(Path archive) throws IOException {
        List<Route> routes = rank();
        List<Route> segmented = routes.stream().filter(Route::ranges).toList();
        Path tmp = Files.createTempFile(archive.getParent(), platform + "-", ".part");
        try {
            if (!segmented.isEmpty()) {
                try {
                    MCEF.getLogger().info("JCEF selected {} ({} ms), 4 concurrent range workers",
                            segmented.getFirst().label(), segmented.getFirst().millis);
                    byRange(tmp, segmented);
                    verify(tmp);
                    Files.move(tmp, archive, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                    return;
                } catch (IOException problem) {
                    if (Thread.currentThread().isInterrupted()) throw problem;
                    MCEF.getLogger().warn("JCEF ranged transfer failed, trying whole-file downloads");
                }
            }
            for (Route route : routes) {
                try {
                    status.setTask("Downloading Chromium from " + route.label());
                    MCEF.getLogger().info("JCEF trying single stream from {}", route.label());
                    wholeFile(route.origin, tmp);
                    verify(tmp);
                } catch (IOException e) {
                    if (Thread.currentThread().isInterrupted()) throw e;
                    MCEF.getLogger().warn("JCEF download or integrity check failed on {} ({})",
                            route.label(), e.getClass().getSimpleName());
                    continue;
                }
                Files.move(tmp, archive, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                return;
            }
            throw new IOException("All JCEF routes failed or SHA-256 mismatch. Check download-mirror(s) or place the verified archive at " + archive);
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    private void verify(Path file) throws IOException {
        if (!pins.getProperty(platform).equals(MCEFDownloader.hash(file))) throw new IOException("SHA-256 mismatch");
    }

    private void wholeFile(URI uri, Path file) throws IOException {
        HttpURLConnection con = open(uri, null, false);
        try {
            if (con.getResponseCode() != 200) throw new IOException("Not a complete download");
            long length = con.getContentLengthLong();
            if (length > LIMIT || (size > 0 && length > 0 && size != length)) throw new IOException("Invalid length");
            try (var in = con.getInputStream(); var out = Files.newOutputStream(file)) {
                transfer(in, out, true, length, size > 0 ? size : LIMIT);
            }
        } finally {
            con.disconnect();
        }
    }

    private void byRange(Path file, List<Route> routes) throws IOException {
        status.setTask("Downloading Chromium from " + routes.getFirst().label() + " (4 connections)");
        AtomicLong completed = new AtomicLong();
        AtomicInteger next = new AtomicInteger();
        // FileChannel positional writes allow disjoint ranges without per-part files or large buffers.
        try (var target = FileChannel.open(file, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING);
             var workers = Executors.newFixedThreadPool(4, Thread.ofPlatform().daemon().name("MCEF-part-", 0).factory())) {
            var done = new ExecutorCompletionService<Void>(workers);
            for (int i = 0; i < 4; i++) done.submit(() -> {
                int part;
                while (!Thread.currentThread().isInterrupted() && (long)(part = next.getAndIncrement()) * BLOCK < size) {
                    int index = part;
                    long offset = (long) part * BLOCK;
                    long count = Math.min(BLOCK, size - offset);
                    List<Route> order = new ArrayList<>(routes);
                    order.sort(Comparator.comparingLong(Route::cost));
                    boolean success = false;
                    // The GitHub release and REST routes can share an asset CDN.
                    // A transient CDN error should not discard progress in the other ranges.
                    if (pins.containsKey(platform + ".dist")) order.addAll(List.copyOf(order));
                    for (Route route : order) {
                        try {
                            range(route.resolved, target, offset, count, pins.getProperty(platform + ".chunk." + index));
                            status.setProgress((float) completed.addAndGet(count) / size);
                            success = true;
                            break;
                        } catch (IOException e) {
                            if (Thread.currentThread().isInterrupted()) throw e;
                            route.failures.incrementAndGet();
                            MCEF.getLogger().warn("JCEF range {} failed on {}, switching routes", index, route.label());
                        }
                    }
                    if (!success) throw new IOException("Could not fetch JCEF range " + index);
                }
                return null;
            });
            try {
                for (int i = 0; i < 4; i++) done.take().get();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new InterruptedIOException("JCEF download interrupted");
            } catch (ExecutionException e) {
                throw new IOException("Range worker failed");
            } finally {
                workers.shutdownNow();
            }
        }
    }

    private void range(URI url, FileChannel file, long start, long count, String hash) throws IOException {
        String bounds = start + "-" + (start + count - 1);
        HttpURLConnection con = open(url, "bytes=" + bounds, false);
        try {
            if (con.getResponseCode() != 206 || !("bytes " + bounds + "/" + size).equals(con.getHeaderField("Content-Range")))
                throw new IOException("Incorrect Content-Range");
            MessageDigest digest = MCEFDownloader.sha256();
            try (var in = new java.security.DigestInputStream(con.getInputStream(), digest)) {
                transfer(in, new BlockWriter(file, start), false, count, count);
            }
            if (hash == null || !hash.equals(HexFormat.of().formatHex(digest.digest())))
                throw new IOException("Incorrect range hash");
        } finally {
            con.disconnect();
        }
    }

    private static final class BlockWriter extends OutputStream {
        private final FileChannel file;
        private long position;
        BlockWriter(FileChannel file, long offset) { this.file = file; position = offset; }
        @Override public void write(int b) throws IOException { write(new byte[]{(byte) b}, 0, 1); }
        @Override public void write(byte[] bytes, int offset, int length) throws IOException {
            ByteBuffer buffer = ByteBuffer.wrap(bytes, offset, length);
            while (buffer.hasRemaining()) position += file.write(buffer, position);
        }
    }

    private void transfer(InputStream input, OutputStream stream, boolean report, long length, long limit) throws IOException {
        byte[] buffer = new byte[128 * 1024];
        long total = 0, checkpoint = 0, since = System.nanoTime();
        int n;
        while ((n = input.read(buffer)) >= 0) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
            total += n;
            if (total > limit) throw new IOException("Oversize JCEF response");
            stream.write(buffer, 0, n);
            if (report && length > 0) status.setProgress((float) total / length);
            long elapsed = System.nanoTime() - since;
            if (elapsed >= TimeUnit.SECONDS.toNanos(20)) {
                if (total - checkpoint < 32 * 1024 * TimeUnit.NANOSECONDS.toSeconds(elapsed))
                    throw new IOException("Stalled JCEF transfer");
                since = System.nanoTime();
                checkpoint = total;
            }
        }
        if (length > 0 && total != length) throw new IOException("Incomplete JCEF response");
    }
}
