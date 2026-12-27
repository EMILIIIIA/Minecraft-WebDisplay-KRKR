package net.montoyo.wd.gal;

import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.BiConsumer;
import java.util.zip.GZIPInputStream;
import javax.net.ssl.HttpsURLConnection;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardCopyOption.*;

/** The client fetches the exact upstream engine matched to the bundled JS glue. */
final class GalRuntime {
    // Only project-controlled constants are used for downloads and clickable help.
    enum Source {
        BUILD("固定构建", "https://66c8e44b.krkr2-pages.pages.dev/index.wasm"),
        MAIN("主站", "https://krkr2.fenghengzhi.com/index.wasm?v=40426910458-1");

        final String label;
        final URI url;
        Source(String label, String url) {
            this.label = label;
            this.url = URI.create(url);
        }
    }
    static final int ATTEMPTS = 4;
    private static final String SHA = "be071f45c31ffe5f850d98e0241ca9ff2d7c5187abf4afb043ad8cab42aa0a7d";
    static final int SIZE = 22_666_739;
    enum Phase { CONNECT, DOWNLOAD, VERIFY, DONE, FAILED }
    record Progress(Source source,int attempt,Phase phase,int bytes,long started) {}
    // Only the IO worker writes progress. The client tick samples it once for all screens.
    static final class Task {
        volatile Progress progress;
        final CompletableFuture<Path> future=CompletableFuture.supplyAsync(this::run,GalLibrary.IO);
        private Path run(){
            try{
                Path path=install(GalLibrary.root(),(src,no)->
                        progress=new Progress(src,no,Phase.CONNECT,0,System.nanoTime()),this);
                update(Phase.DONE,SIZE);
                return path;
            }catch(IOException|RuntimeException e){
                if(progress!=null)update(Phase.FAILED,progress.bytes);
                throw new CompletionException(e);
            }
        }
        void update(Phase phase,int bytes){
            Progress p=progress;
            if(p!=null)progress=new Progress(p.source,p.attempt,phase,bytes,p.started);
        }
    }
    private static Task current;
    private GalRuntime() {}

    // Concurrent screens share a single check and a single download. A manual retry may start a new one.
    static synchronized Task prepare() {
        if (current == null || current.future.isDone()) current=new Task();
        return current;
    }

    private static boolean verified(Path file) throws IOException {
        return Files.isRegularFile(file, NOFOLLOW_LINKS) && Files.size(file) == SIZE && SHA.equals(GalLibrary.hash(file));
    }

    static Path cacheFile(Path library) {
        return library.resolve(".runtime").resolve("index.wasm");
    }

    static Path install(Path library, BiConsumer<Source, Integer> onDownload) throws IOException {
        return install(library,onDownload,null);
    }

    private static Path install(Path library, BiConsumer<Source, Integer> onDownload,Task task) throws IOException {
        Path engine = cacheFile(library);
        Path dir = engine.getParent();
        Files.createDirectories(dir);
        if (!Files.isDirectory(dir, NOFOLLOW_LINKS)) throw new IOException("KRKR 缓存目录不可用");
        if (verified(engine)) return engine;

        for (int attempt = 1; ; attempt++) {
            // Fail over immediately. Retry both without compression if the first round fails.
            Source source = attempt % 2 == 1 ? Source.BUILD : Source.MAIN;
            onDownload.accept(source, attempt);
            try {
                download(engine, source, attempt <= 2,task);
                return engine;
            } catch (IOException ex) {
                System.getLogger(GalRuntime.class.getName()).log(System.Logger.Level.WARNING,
                        "KRKR " + source + " download attempt " + attempt + " failed: " + ex);
                if (attempt >= ATTEMPTS) throw ex;
                if (source == Source.BUILD) continue;
                try {
                    Thread.sleep(1_000L);
                } catch (InterruptedException stop) {
                    Thread.currentThread().interrupt();
                    throw new InterruptedIOException("KRKR 下载中断");
                }
            }
        }
    }

    private static void download(Path engine, Source source, boolean gzip,Task task) throws IOException {
        Path tmp = Files.createTempFile(engine.getParent(), "index-", ".part");
        try {
            var conn = (HttpsURLConnection) source.url.toURL().openConnection();
            conn.setRequestProperty("Accept-Encoding", gzip ? "gzip" : "identity");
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
                        if(task!=null)task.update(Phase.DOWNLOAD,received);
                    }
                    if (received != SIZE) throw new IOException("KRKR 下载不完整 (" + received + "/" + SIZE + ")");
                }
            } finally {
                conn.disconnect();
            }
            if(task!=null)task.update(Phase.VERIFY,SIZE);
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
