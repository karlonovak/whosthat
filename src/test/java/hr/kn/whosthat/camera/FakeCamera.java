package hr.kn.whosthat.camera;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.regex.Pattern;

/** Minimal Hikvision look-alike: /pic (JPEG-ish bytes) and /alert (line stream), with Digest, Basic or no auth. */
class FakeCamera implements AutoCloseable {

    enum Auth {NONE, BASIC, DIGEST}

    static final String USER = "u";
    static final String PASS = "p";
    private static final String REALM = "cam";
    private static final String NONCE = "abc";

    private final HttpServer server;
    private final Auth auth;
    private final CountDownLatch release = new CountDownLatch(1);
    final List<String> authorizationHeaders = new CopyOnWriteArrayList<>();
    volatile boolean digestValid;

    byte[] picture = new byte[0];
    int picStatus = 200;
    long picDelayMs = 0;
    String[] alertLines = new String[0];
    long alertDelayMs = 0;
    boolean alertHangs = false;

    FakeCamera(Auth auth) throws IOException {
        this.auth = auth;
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/pic", ex -> authenticated(ex, this::pic));
        server.createContext("/alert", ex -> authenticated(ex, this::alert));
        server.setExecutor(java.util.concurrent.Executors.newCachedThreadPool(r -> {
            var t = new Thread(r);
            t.setDaemon(true);
            return t;
        }));
        server.start();
    }

    String url(String path) {
        return "http://127.0.0.1:" + server.getAddress().getPort() + path;
    }

    @Override
    public void close() {
        release.countDown();
        server.stop(0);
    }

    private interface Handler {
        void handle(HttpExchange ex) throws IOException;
    }

    private void authenticated(HttpExchange ex, Handler next) throws IOException {
        try {
            var header = ex.getRequestHeaders().getFirst("Authorization");
            if (header != null) {
                authorizationHeaders.add(header);
            }
            if (auth == Auth.BASIC && !validBasic(header)) {
                ex.getResponseHeaders().add("WWW-Authenticate", "Basic realm=\"" + REALM + "\"");
                ex.sendResponseHeaders(401, -1);
                return;
            }
            if (auth == Auth.DIGEST) {
                if (!validDigest(header, ex.getRequestMethod())) {
                    ex.getResponseHeaders().add("WWW-Authenticate",
                            "Digest realm=\"" + REALM + "\", nonce=\"" + NONCE + "\", qop=\"auth\"");
                    ex.sendResponseHeaders(401, -1);
                    return;
                }
                digestValid = true;
            }
            next.handle(ex);
        } finally {
            ex.close();
        }
    }

    private static boolean validBasic(String header) {
        var expected = "Basic " + java.util.Base64.getEncoder()
                .encodeToString((USER + ":" + PASS).getBytes(StandardCharsets.UTF_8));
        return expected.equals(header);
    }

    private static boolean validDigest(String header, String method) {
        if (header == null || !header.startsWith("Digest ")) {
            return false;
        }
        Map<String, String> p = new HashMap<>();
        var m = Pattern.compile("(\\w+)=(?:\"([^\"]*)\"|([^,\\s]*))").matcher(header.substring(7));
        while (m.find()) {
            p.put(m.group(1), m.group(2) != null ? m.group(2) : m.group(3));
        }
        var ha1 = md5(USER + ":" + REALM + ":" + PASS);
        var ha2 = md5(method + ":" + p.get("uri"));
        var expected = md5(ha1 + ":" + NONCE + ":" + p.get("nc") + ":" + p.get("cnonce") + ":auth:" + ha2);
        return USER.equals(p.get("username")) && NONCE.equals(p.get("nonce")) && expected.equals(p.get("response"));
    }

    private static String md5(String s) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("MD5").digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private void pic(HttpExchange ex) throws IOException {
        sleep(picDelayMs);
        if (picStatus != 200) {
            ex.sendResponseHeaders(picStatus, -1);
            return;
        }
        ex.sendResponseHeaders(200, picture.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(picture);
        }
    }

    private void alert(HttpExchange ex) throws IOException {
        ex.sendResponseHeaders(200, 0); // chunked
        var out = ex.getResponseBody();
        for (var line : alertLines) {
            sleep(alertDelayMs);
            out.write((line + "\r\n").getBytes(StandardCharsets.UTF_8));
            out.flush();
        }
        if (alertHangs) {
            try {
                release.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
