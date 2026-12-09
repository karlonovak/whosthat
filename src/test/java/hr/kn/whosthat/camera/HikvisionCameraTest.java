package hr.kn.whosthat.camera;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class HikvisionCameraTest {

    private static final Duration LONG = Duration.ofSeconds(5);

    private FakeCamera fake;

    @AfterEach
    void stopServer() {
        if (fake != null) {
            fake.close();
        }
    }

    private HikvisionCamera camera(String user, String pass, Duration snapshotTimeout, Duration idle) {
        return new HikvisionCamera(fake.url("/pic"), fake.url("/alert"), user, pass, snapshotTimeout, idle);
    }

    private byte[] jpegLike() {
        var bytes = new byte[500_000];
        new Random(1).nextBytes(bytes);
        return bytes;
    }

    @Test
    void snapshotWithDigestAuth() throws IOException {
        fake = new FakeCamera(FakeCamera.Auth.DIGEST);
        fake.picture = jpegLike();

        var result = camera("u", "p", LONG, LONG).snapshot();

        assertThat(result).isEqualTo(fake.picture);
        assertThat(fake.digestValid).isTrue();
    }

    @Test
    void snapshotWithBasicAuth() throws IOException {
        fake = new FakeCamera(FakeCamera.Auth.BASIC);
        fake.picture = jpegLike();

        var result = camera("u", "p", LONG, LONG).snapshot();

        assertThat(result).isEqualTo(fake.picture);
        assertThat(fake.authorizationHeaders).anyMatch(h -> h.startsWith("Basic "));
    }

    @Test
    void snapshotWithoutCredentialsWhenUserEmpty() throws IOException {
        fake = new FakeCamera(FakeCamera.Auth.NONE);
        fake.picture = jpegLike();

        var result = camera("", "", LONG, LONG).snapshot();

        assertThat(result).isEqualTo(fake.picture);
        assertThat(fake.authorizationHeaders).isEmpty();
    }

    @Test
    void snapshotTimesOut() throws IOException {
        fake = new FakeCamera(FakeCamera.Auth.NONE);
        fake.picDelayMs = 2000;
        var camera = camera("", "", Duration.ofMillis(300), LONG);

        var start = System.nanoTime();
        assertThatThrownBy(camera::snapshot).isInstanceOf(IOException.class);
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofMillis(1500));
    }

    @Test
    void snapshotNon2xxThrows() throws IOException {
        fake = new FakeCamera(FakeCamera.Auth.NONE);
        fake.picStatus = 500;

        assertThatThrownBy(() -> camera("", "", LONG, LONG).snapshot())
                .isInstanceOf(IOException.class)
                .hasMessageContaining("500");
    }

    @Test
    void streamDeliversLinesThenReturnsOnClose() throws IOException {
        fake = new FakeCamera(FakeCamera.Auth.DIGEST);
        fake.alertLines = new String[]{"a", "<eventType>VMD</eventType>", "b"};
        List<String> lines = new ArrayList<>();

        camera("u", "p", LONG, LONG).streamMotion(lines::add);

        assertThat(lines).containsExactly("a", "<eventType>VMD</eventType>", "b");
    }

    @Test
    void streamIdleTimeout() throws IOException {
        fake = new FakeCamera(FakeCamera.Auth.NONE);
        fake.alertLines = new String[]{"a"};
        fake.alertHangs = true;
        List<String> lines = new ArrayList<>();
        var camera = camera("", "", LONG, Duration.ofMillis(300));

        var start = System.nanoTime();
        assertThatThrownBy(() -> camera.streamMotion(lines::add)).isInstanceOf(SocketTimeoutException.class);
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofMillis(1500));
        assertThat(lines).containsExactly("a");
    }

    @Test
    void callbackExceptionAbortsStreamPromptly() throws IOException {
        fake = new FakeCamera(FakeCamera.Auth.NONE);
        fake.alertLines = new String[]{"a"};
        fake.alertHangs = true;
        var boom = new IllegalStateException("boom");
        var camera = camera("", "", LONG, Duration.ofSeconds(5));

        var start = System.nanoTime();
        assertThatThrownBy(() -> camera.streamMotion(line -> {
            throw boom;
        })).isSameAs(boom);
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofMillis(1000));
    }
}
