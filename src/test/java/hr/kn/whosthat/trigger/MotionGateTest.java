package hr.kn.whosthat.trigger;

import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MotionGateTest {

    private final MotionGate gate = new MotionGate(Duration.ofSeconds(5), Duration.ofSeconds(60));

    @Test
    void firstMotionDetects() {
        assertTrue(gate.shouldDetect(System.currentTimeMillis()));
    }

    @Test
    void motionWithin5sAfterMissIsSkipped() {
        long t = 1_000_000;
        gate.record(t, false);
        assertFalse(gate.shouldDetect(t + 5000));
        assertTrue(gate.shouldDetect(t + 5001));
    }

    @Test
    void hitSuppressesFor65s() {
        long t = 1_000_000;
        gate.record(t, true);
        assertFalse(gate.shouldDetect(t + 65_000));
        assertTrue(gate.shouldDetect(t + 65_001));
    }
}
