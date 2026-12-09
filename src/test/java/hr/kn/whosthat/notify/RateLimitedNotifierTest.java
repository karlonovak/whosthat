package hr.kn.whosthat.notify;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class RateLimitedNotifierTest {

    private static final long T = 1_000_000;

    private final AtomicLong clock = new AtomicLong(T);
    private int calls = 0;
    private boolean fail = false;

    private final Notifier delegate = (jpeg, caption) -> {
        calls++;
        if (fail) {
            throw new RuntimeException("boom");
        }
    };

    private final RateLimitedNotifier notifier =
            new RateLimitedNotifier(delegate, Duration.ofSeconds(60), clock::get);

    @Test
    void firstSendGoesThrough() {
        notifier.send(new byte[0], "x");
        assertThat(calls).isEqualTo(1);
    }

    @Test
    void secondSendWithinIntervalIsDropped() {
        notifier.send(new byte[0], "x");
        clock.set(T + 59_999);
        notifier.send(new byte[0], "x");
        assertThat(calls).isEqualTo(1);
        clock.set(T + 60_001);
        notifier.send(new byte[0], "x");
        assertThat(calls).isEqualTo(2);
    }

    @Test
    void failedSendDoesNotStartInterval() {
        fail = true;
        assertThatThrownBy(() -> notifier.send(new byte[0], "x")).isInstanceOf(RuntimeException.class);
        fail = false;
        clock.set(T + 6000);
        notifier.send(new byte[0], "x");
        assertThat(calls).isEqualTo(2);
    }
}
