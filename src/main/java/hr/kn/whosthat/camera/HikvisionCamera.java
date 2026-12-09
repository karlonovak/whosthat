package hr.kn.whosthat.camera;

import org.apache.hc.client5.http.auth.AuthScope;
import org.apache.hc.client5.http.auth.UsernamePasswordCredentials;
import org.apache.hc.client5.http.classic.methods.HttpGet;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.impl.auth.BasicCredentialsProvider;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.core5.http.io.entity.EntityUtils;
import org.apache.hc.core5.util.Timeout;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.function.Consumer;

public class HikvisionCamera implements Camera {

    private final CloseableHttpClient client;
    private final String snapshotUrl;
    private final String motionUrl;
    private final Duration snapshotTimeout;
    private final Duration motionIdleTimeout;

    public HikvisionCamera(String snapshotUrl, String motionUrl, String user, String pass,
                           Duration snapshotTimeout, Duration motionIdleTimeout) {
        this.snapshotUrl = snapshotUrl;
        this.motionUrl = motionUrl;
        this.snapshotTimeout = snapshotTimeout;
        this.motionIdleTimeout = motionIdleTimeout;

        var connectionManager = PoolingHttpClientConnectionManagerBuilder.create()
                .setDefaultConnectionConfig(ConnectionConfig.custom()
                        .setConnectTimeout(Timeout.ofSeconds(10))
                        .build())
                .build();
        var builder = HttpClients.custom().setConnectionManager(connectionManager);
        if (user != null && !user.isEmpty()) {
            // Credentials are scoped to the host:port of each URL (normally the same one), so they are never sent
            // anywhere else; Apache picks Digest or Basic from the server's challenge.
            var provider = new BasicCredentialsProvider();
            var credentials = new UsernamePasswordCredentials(user, pass.toCharArray());
            for (var url : new String[]{snapshotUrl, motionUrl}) {
                var uri = URI.create(url);
                provider.setCredentials(new AuthScope(uri.getScheme(), uri.getHost(), port(uri), null, null), credentials);
            }
            builder.setDefaultCredentialsProvider(provider);
        }
        this.client = builder.build();
    }

    private static int port(URI uri) {
        return uri.getPort() != -1 ? uri.getPort() : "https".equals(uri.getScheme()) ? 443 : 80;
    }

    @Override
    public byte[] snapshot() throws IOException {
        return client.execute(request(snapshotUrl, snapshotTimeout), response -> {
            if (response.getCode() / 100 != 2) {
                throw new IOException("Snapshot request failed with HTTP " + response.getCode());
            }
            return EntityUtils.toByteArray(response.getEntity());
        });
    }

    @Override
    public void streamMotion(Consumer<String> onLine) throws IOException {
        var get = request(motionUrl, motionIdleTimeout);
        client.execute(get, response -> {
            if (response.getCode() / 100 != 2) {
                throw new IOException("Motion request failed with HTTP " + response.getCode());
            }
            try (var reader = new BufferedReader(
                    new InputStreamReader(response.getEntity().getContent(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    try {
                        onLine.accept(line);
                    } catch (RuntimeException | Error e) {
                        // Abort first: closing the reader would otherwise try to drain the endless stream.
                        get.cancel();
                        throw e;
                    }
                }
            }
            return null;
        });
    }

    private static HttpGet request(String url, Duration timeout) {
        var get = new HttpGet(url);
        get.setConfig(RequestConfig.custom().setResponseTimeout(Timeout.ofMilliseconds(timeout.toMillis())).build());
        return get;
    }
}
