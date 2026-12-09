package hr.kn.whosthat.trigger;

import java.time.Duration;

/** Debounce for motion events: at most one detection per interval, and a longer pause after a person was found. */
public class MotionGate {

    private final long minIntervalMs;
    private final long suppressAfterHitMs;
    private volatile long mark = 0;

    public MotionGate(Duration minInterval, Duration suppressAfterHit) {
        this.minIntervalMs = minInterval.toMillis();
        this.suppressAfterHitMs = suppressAfterHit.toMillis();
    }

    public boolean shouldDetect(long now) {
        return now - mark > minIntervalMs;
    }

    public void record(long triggeredAt, boolean personFound) {
        mark = personFound ? triggeredAt + suppressAfterHitMs : triggeredAt;
    }
}
