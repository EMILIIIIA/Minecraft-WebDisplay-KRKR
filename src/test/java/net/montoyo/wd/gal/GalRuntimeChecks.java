package net.montoyo.wd.gal;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.URLConnection;
import java.net.URLStreamHandler;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.cert.Certificate;
import java.util.zip.GZIPOutputStream;
import javax.net.ssl.HttpsURLConnection;

/** Run in the isolated checkEngineCache JVM. Never connect to the real hosts or write to the fixture. */
public final class GalRuntimeChecks {
    private static final String BUILD = "https://66c8e44b.krkr2-pages.pages.dev/index.wasm";
    private static final String MAIN = "https://krkr2.fenghengzhi.com/index.wasm?v=40426910458-1";
    private enum Response { OK, GZIP, MISSING, TIMEOUT, TRUNCATED, WRONG_HASH }
    private static byte[] valid, compressed;
    private static Response[] plan;
    private static int attempts, requests;

    private static final class Connection extends HttpsURLConnection {
        private final Response response;
        Connection(URL url, Response response) {
            super(url);
            this.response = response;
        }
        public void connect() {}
        public void disconnect() {}
        public boolean usingProxy() { return false; }
        public String getCipherSuite() { return ""; }
        public Certificate[] getLocalCertificates() { return null; }
        public Certificate[] getServerCertificates() { return null; }
        public int getResponseCode() throws IOException {
            if (getInstanceFollowRedirects()) throw new AssertionError("Unpinned redirect");
            if (response == Response.TIMEOUT) throw new SocketTimeoutException("offline");
            return response == Response.MISSING ? 404 : 200;
        }
        public String getContentEncoding() { return response == Response.GZIP ? "gzip" : "identity"; }
        public InputStream getInputStream() {
            return new ByteArrayInputStream(switch (response) {
                case OK -> valid;
                case GZIP -> compressed;
                case TRUNCATED -> new byte[5_000_000];
                case WRONG_HASH -> new byte[valid.length];
                default -> throw new AssertionError("Read after request failure");
            });
        }
    }

    private static void check(Path dir, Path fixture, boolean success, Response... expected) throws Exception {
        attempts = requests = 0;
        plan = expected;
        Path wasm = dir.resolve(".runtime/index.wasm");
        if (expected.length > 0) Files.writeString(wasm, "invalid");
        try {
            Path installed = GalRuntime.install(dir, (source, attempt) -> {
                if (attempt != ++attempts || attempt > plan.length || wasm.toFile().length() != 7)
                    throw new AssertionError("Unexpected request or premature publication");
                String address = attempt % 2 == 1 ? BUILD : MAIN;
                if (!source.url.toString().equals(address)) throw new AssertionError("Wrong UI source");
            });
            if (!success || !wasm.equals(installed) || Files.mismatch(wasm, fixture) != -1)
                throw new AssertionError("Cache mismatch");
        } catch (IOException error) {
            if (success || !Files.readString(wasm).equals("invalid")) throw error;
        }
        if (attempts != expected.length || requests != attempts) throw new AssertionError("Unexpected retries");
        try (var files = Files.list(wasm.getParent())) {
            if (files.count() != 1) throw new AssertionError("Partial files remain");
        }
    }

    public static void main(String[] args) throws Exception {
        Path fixture = Path.of(args[0]);
        valid = Files.readAllBytes(fixture);
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        try (var gz = new GZIPOutputStream(data)) { gz.write(valid); }
        compressed = data.toByteArray();
        URL.setURLStreamHandlerFactory(s -> "https".equals(s) ? new URLStreamHandler() {
            protected URLConnection openConnection(URL url) {
                if (requests >= plan.length || !url.toString().equals(requests % 2 == 0 ? BUILD : MAIN))
                    throw new AssertionError("Unexpected engine URL " + url);
                return new Connection(url, plan[requests++]);
            }
        } : null);
        Path dir = Files.createTempDirectory("krkr-cache-test-");
        Path runtime = dir.resolve(".runtime");
        try {
            Files.createDirectory(runtime);
            check(dir, fixture, true, Response.GZIP); // pinned deployment available
            check(dir, fixture, true); // warm cache, no network
            check(dir, fixture, true, Response.MISSING, Response.OK);
            check(dir, fixture, true, Response.TIMEOUT, Response.GZIP);
            check(dir, fixture, true, Response.TRUNCATED, Response.WRONG_HASH, Response.OK);
            check(dir, fixture, false, Response.TIMEOUT, Response.MISSING, Response.TRUNCATED, Response.WRONG_HASH);
            Files.copy(fixture, runtime.resolve("index.wasm"), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            check(dir, fixture, true); // manual install after both sources fail
            System.out.println("Engine cache, pinned build, fallback, verification and manual recovery checks passed");
        } finally {
            Files.deleteIfExists(runtime.resolve("index.wasm"));
            Files.deleteIfExists(runtime);
            Files.deleteIfExists(dir);
        }
    }
}
