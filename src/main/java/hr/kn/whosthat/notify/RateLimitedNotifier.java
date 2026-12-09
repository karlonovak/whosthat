package hr.kn.whosthat.notify;

import java.time.Duration;
import java.util.function.LongSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Drops sends that arrive within minInterval of the previous attempt (failed attempts count). */
public class RateLimitedNotifier implements Notifier {

    private static final Logger log = LoggerFactory.getLogger(RateLimitedNotifier.class);

    private final Notifier delegate;
    private final long minIntervalMillis;
    private final LongSupplier nowMillis;
    private long lastAttempt = 0;

    public RateLimitedNotifier(Notifier delegate, Duration minInterval, LongSupplier nowMillis) {
        this.delegate = delegate;
        this.minIntervalMillis = minInterval.toMillis();
        this.nowMillis = nowMillis;
    }

    @Override
    public synchronized void send(byte[] jpeg, String caption) {
        if (nowMillis.getAsLong() - lastAttempt <= minIntervalMillis) {
            return;
        }
        try {
            log.info("Notifying user via Telegram");
            delegate.send(jpeg, caption);
        } finally {
            lastAttempt = nowMillis.getAsLong();
        }
    }
}
