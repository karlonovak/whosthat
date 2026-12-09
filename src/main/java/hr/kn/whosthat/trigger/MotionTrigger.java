package hr.kn.whosthat.trigger;

import hr.kn.whosthat.camera.Camera;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;

/** Runs detection on VMD lines of the camera's motion stream, reconnecting forever when the stream ends or fails. */
public class MotionTrigger {

    private static final Logger logger = LoggerFactory.getLogger(MotionTrigger.class);

    private final Camera camera;
    private final MotionGate gate;
    private final BooleanSupplier detection;
    private final LongSupplier nowMillis;
    private final Duration reconnectDelay;
    private final AtomicLong events = new AtomicLong();

    public MotionTrigger(Camera camera, MotionGate gate, BooleanSupplier detection, LongSupplier nowMillis,
                         Duration reconnectDelay) {
        this.camera = camera;
        this.gate = gate;
        this.detection = detection;
        this.nowMillis = nowMillis;
        this.reconnectDelay = reconnectDelay;
    }

    /**
     * Blocking loop; ends only on interrupt. Exceptions from the stream are logged and retried; an Error is not
     * caught, so it ends the loop and the caller can fail loudly.
     */
    public void run() {
        logger.info("Starting observer in motion mode...");
        while (!Thread.currentThread().isInterrupted()) {
            String reason = "stream closed";
            try {
                camera.streamMotion(this::onLine);
            } catch (Exception e) {
                reason = String.valueOf(e);
            }
            logger.warn("Motion stream terminated, reconnecting in {}s... ({})",
                    reconnectDelay.toMillis() / 1000.0, reason);
            try {
                Thread.sleep(reconnectDelay.toMillis());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /** Returns the number of stream lines since the last call. Safe to call from another thread. */
    public long takeEventCount() {
        return events.getAndSet(0);
    }

    private void onLine(String line) {
        events.incrementAndGet();
        if (!line.contains("VMD")) {
            return;
        }
        long now = nowMillis.getAsLong();
        if (!gate.shouldDetect(now)) {
            return;
        }
        boolean found = false;
        try {
            found = detection.getAsBoolean();
        } catch (RuntimeException e) {
            // keep reading the same stream; a failed detection counts as a miss
            logger.error("Detection failed", e);
        }
        gate.record(now, found);
    }
}
