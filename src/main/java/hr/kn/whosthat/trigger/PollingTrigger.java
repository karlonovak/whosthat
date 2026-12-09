package hr.kn.whosthat.trigger;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.function.BooleanSupplier;

/** Runs detection at a fixed rate. */
public class PollingTrigger {

    private static final Logger logger = LoggerFactory.getLogger(PollingTrigger.class);

    private final BooleanSupplier detection;
    private final Duration period;

    public PollingTrigger(BooleanSupplier detection, Duration period) {
        this.detection = detection;
        this.period = period;
    }

    public void start() {
        logger.info("Starting observer in scheduled mode...");
        Executors.newSingleThreadScheduledExecutor().scheduleAtFixedRate(this::runSafely, 0,
                period.toMillis(), java.util.concurrent.TimeUnit.MILLISECONDS);
    }

    private void runSafely() {
        try {
            detection.getAsBoolean();
        } catch (RuntimeException e) {
            logger.error("Detection failed", e);
        } catch (Error e) {
            logger.error("Fatal error, exiting", e);
            System.exit(1); // an Error would silently cancel the schedule; let Docker restart the container
        }
    }
}
