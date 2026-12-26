package net.montoyo.wd.gal;

import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.util.function.IntConsumer;
import java.util.zip.GZIPInputStream;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import javax.net.ssl.HttpsURLConnection;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardCopyOption.*;

/** The client fetches the exact upstream engine matched to the bundled JS glue. */
final class GalRuntime {
    private static final URI SOURCE = URI.create("https://krkr2.fenghengzhi.com/index.wasm?v=40426910458-1");
    private static final String SHA = "be071f45c31ffe5f850d98e0241ca9ff2d7c5187abf4afb043ad8cab42aa0a7d";
    private static final int SIZE = 22_666_739;
    private static CompletableFuture<Path> current;
    private GalRuntime() {}

    // Concurrent screens share a single check and a single download. A manual retry may start a new one.
    static synchronized CompletableFuture<Path> prepare(IntConsumer onDownload) {
        if (current == null || current.isCompletedExceptionally()) {
            current = CompletableFuture.supplyAsync(() -> {
                try {
                    return install(GalLibrary.root(), onDownload);
                } catch (IOException e) {
                    throw new CompletionException(e);
                }
            }, GalLibrary.IO);
        }
        return current;
    }

    private static boolean verified(Path file) throws IOException {
        return Files.isRegularFile(file, NOFOLLOW_LINKS) && Files.size(file) == SIZE && SHA.equals(GalLibrary.hash(file));
    }

    static Path install(Path library, IntConsumer onDownload) throws IOException {
        Path dir = library.resolve(".runtime");
        Files.createDirectories(dir);
        if (!Files.isDirectory(dir, NOFOLLOW_LINKS)) throw new IOException("KRKR 缓存目录不可用");
        Path engine = dir.resolve("index.wasm");
        if (verified(engine)) return engine;

        for (int attempt = 1; ; attempt++) {
            onDownload.accept(attempt);
            try {
                download(dir, engine, attempt);
                return engine;
            } catch (IOException ex) {
                if (attempt == 4) throw ex;
                System.getLogger(GalRuntime.class.getName()).log(System.Logger.Level.WARNING,
                        "KRKR download attempt " + attempt + " failed: " + ex);
                try {
                    Thread.sleep(1000L << (attempt - 1));
                } catch (InterruptedException stop) {
                    Thread.currentThread().interrupt();
                    throw new InterruptedIOException("KRKR 下载中断");
                }
            }
        }
    }

    private static void download(Path dir, Path engine, int attempt) throws IOException {
        Path tmp = Files.createTempFile(dir, "index-", ".part");
        try {
            // The build query and the canonical path may hit different upstream caches.
            // The expected size and SHA-256 stay pinned for both.
            URI source = attempt % 2 == 1 ? SOURCE : SOURCE.resolve("index.wasm");
            var conn = (HttpsURLConnection) source.toURL().openConnection();
            conn.setRequestProperty("Accept-Encoding", attempt == 4 ? "identity" : "gzip");
            conn.setRequestProperty("Accept", "application/wasm");
            conn.setUseCaches(false);
            conn.setConnectTimeout(15_000);
            conn.setReadTimeout(30_000);
            conn.setInstanceFollowRedirects(false);
            try {
                int status = conn.getResponseCode();
                if (status != 200) throw new IOException("KRKR 下载失败 HTTP " + status);
                try (var raw = conn.getInputStream();
                     InputStream in = "gzip".equalsIgnoreCase(conn.getContentEncoding()) ? new GZIPInputStream(raw, 65536) : raw;
                     var out = Files.newOutputStream(tmp, NOFOLLOW_LINKS)) {
                    byte[] block = new byte[64 * 1024];
                    int received = 0;
                    for (int n; (n = in.read(block)) != -1;) {
                        received += n;
                        if (received > SIZE) throw new IOException("KRKR 文件超出预期长度");
                        out.write(block, 0, n);
                    }
                    if (received != SIZE) throw new IOException("KRKR 下载不完整 (" + received + "/" + SIZE + ")");
                }
            } finally {
                conn.disconnect();
            }
            if (!verified(tmp)) throw new IOException("KRKR 文件校验失败");
            try {
                Files.move(tmp, engine, ATOMIC_MOVE, REPLACE_EXISTING);
            } catch (java.nio.file.AtomicMoveNotSupportedException unsupported) {
                Files.move(tmp, engine, REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(tmp);
        }
    }
}
