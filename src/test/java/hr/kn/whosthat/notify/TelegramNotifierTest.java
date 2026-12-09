package hr.kn.whosthat.notify;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class TelegramNotifierTest {

    private static final String OK = "{\"ok\":true,\"result\":{\"message_id\":1,\"date\":0,\"chat\":{\"id\":42,\"type\":\"group\"}}}";
    private static final String REJECTED = "{\"ok\":false,\"error_code\":400,\"description\":\"Bad Request: chat not found\"}";
    private static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, 1, 2, 3};

    private HttpServer server;
    private final List<String> paths = new CopyOnWriteArrayList<>();
    private final AtomicInteger requests = new AtomicInteger();

    /** Each request gets the next behaviour from the list; the last one repeats. */
    private TelegramNotifier notifier(String... behaviours) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newCachedThreadPool());
        server.createContext("/", exchange -> {
            int n = requests.getAndIncrement();
            paths.add(exchange.getRequestURI().getPath());
            exchange.getRequestBody().readAllBytes();
            String behaviour = behaviours[Math.min(n, behaviours.length - 1)];
            switch (behaviour) {
                case "stall" -> sleep(2000);
                case "ok" -> respond(exchange, 200, OK);
                case "rejected" -> respond(exchange, 400, REJECTED);
                default -> throw new IllegalArgumentException(behaviour);
            }
            exchange.close();
        });
        server.start();
        String apiUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/bot";
        return new TelegramNotifier("TOKEN", 42, apiUrl, Duration.ofMillis(300));
    }

    @AfterEach
    void stop() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void sendsThePhotoOnce() throws IOException {
        notifier("ok").send(JPEG, "A person!");

        assertThat(requests).hasValue(1);
        assertThat(paths).containsExactly("/botTOKEN/sendPhoto");
    }

    @Test
    void retriesOnceAfterAStalledSend() throws IOException {
        notifier("stall", "ok").send(JPEG, "A person!");

        assertThat(requests).hasValue(2);
    }

    @Test
    void throwsWhenTheRetryFailsToo() throws IOException {
        TelegramNotifier notifier = notifier("stall");

        assertThatThrownBy(() -> notifier.send(JPEG, "A person!")).isInstanceOf(RuntimeException.class);
        assertThat(requests).hasValue(2);
    }

    @Test
    void doesNotRetryARejectedSend() throws IOException {
        notifier("rejected").send(JPEG, "A person!");

        assertThat(requests).hasValue(1);
    }

    @Test
    void prefersIpv4Addresses() throws IOException {
        assertThat(TelegramNotifier.preferIpv4("localhost")).isNotEmpty()
                .allSatisfy(a -> assertThat(a).isInstanceOf(java.net.Inet4Address.class));
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
