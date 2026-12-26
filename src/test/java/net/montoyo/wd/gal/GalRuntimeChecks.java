package net.montoyo.wd.gal;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.URL;
import java.net.URLConnection;
import java.net.URLStreamHandler;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.cert.Certificate;
import java.util.zip.GZIPOutputStream;
import javax.net.ssl.HttpsURLConnection;

/** Run only in the checkEngineCache JVM. No actual network requests or writes to the supplied fixture. */
public final class GalRuntimeChecks {
    private static byte[] compressed;
    private static int attempts;

    private static final class Connection extends HttpsURLConnection {
        Connection(URL url) { super(url); }
        public void connect() {}
        public void disconnect() {}
        public boolean usingProxy() { return false; }
        public String getCipherSuite() { return ""; }
        public Certificate[] getLocalCertificates() { return null; }
        public Certificate[] getServerCertificates() { return null; }
        public int getResponseCode() { return 200; }
        public String getContentEncoding() { return attempts == 3 ? "gzip" : "identity"; }
        public InputStream getInputStream() {
            return new ByteArrayInputStream(switch (attempts) {
                case 1 -> new byte[5_000_000];  // truncated transfer
                case 2 -> new byte[22_666_739]; // complete length, wrong hash
                case 3 -> compressed;
                default -> throw new AssertionError("Unexpected fetch " + attempts);
            });
        }
    }

    public static void main(String[] args) throws Exception {
        Path fixture = Path.of(args[0]);
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        try (var gz = new GZIPOutputStream(data)) { Files.copy(fixture, gz); }
        compressed = data.toByteArray();
        URL.setURLStreamHandlerFactory(s -> "https".equals(s) ? new URLStreamHandler() {
            protected URLConnection openConnection(URL u) {
                if (!"krkr2.fenghengzhi.com".equals(u.getHost()) || !"/index.wasm".equals(u.getPath()))
                    throw new AssertionError(u);
                return new Connection(u);
            }
        } : null);
        Path dir = Files.createTempDirectory("krkr-cache-test-");
        Path runtime = dir.resolve(".runtime");
        Path wasm = runtime.resolve("index.wasm");
        try {
            Files.createDirectory(runtime);
            Files.writeString(wasm, "invalid");
            GalRuntime.install(dir, n -> {
                if (n != ++attempts || wasm.toFile().length() != 7) throw new AssertionError("Invalid publication");
            });
            if (attempts != 3 || Files.mismatch(wasm, fixture) != -1) throw new AssertionError("Cache mismatch");
            try (var files = Files.list(runtime)) {
                if (files.count() != 1) throw new AssertionError("Partial files remain");
            }
            GalRuntime.install(dir, n -> { throw new AssertionError("Unexpected cache miss"); });
            System.out.println("Engine cache and download retry checks passed");
        } finally {
            Files.deleteIfExists(wasm);
            Files.deleteIfExists(runtime);
            Files.deleteIfExists(dir);
        }
    }
}
