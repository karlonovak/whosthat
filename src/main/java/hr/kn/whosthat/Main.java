package hr.kn.whosthat;

import hr.kn.whosthat.camera.HikvisionCamera;
import hr.kn.whosthat.detect.Detectors;
import hr.kn.whosthat.detect.PeopleDetector;
import hr.kn.whosthat.image.Cropper;
import hr.kn.whosthat.image.Images;
import hr.kn.whosthat.notify.RateLimitedNotifier;
import hr.kn.whosthat.notify.TelegramNotifier;
import hr.kn.whosthat.trigger.MotionGate;
import hr.kn.whosthat.trigger.MotionTrigger;
import hr.kn.whosthat.trigger.PollingTrigger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

public final class Main {

    private static final Logger logger = LoggerFactory.getLogger(Main.class);

    private Main() {
    }

    public static void main(String[] args) {
        Config config;
        try {
            config = Config.fromEnv(System.getenv());
        } catch (IllegalArgumentException e) {
            logger.error("Invalid configuration: {}", e.getMessage());
            System.exit(2);
            return;
        }

        Images.loadOpenCv();

        PeopleDetector detector;
        try {
            Detectors.requireModelFiles(config);
            detector = Detectors.create(config);
        } catch (IllegalArgumentException e) {
            logger.error("Invalid configuration: {}", e.getMessage());
            System.exit(2);
            return;
        }

        var camera = new HikvisionCamera(config.camAddress(), config.motionAddress(), config.camUser(),
                config.camPass(), Duration.ofSeconds(20), Duration.ofSeconds(60));
        var notifier = new RateLimitedNotifier(
                new TelegramNotifier(config.telegramToken(), config.telegramChatId()),
                Duration.ofSeconds(config.telegramThresholdSeconds()), System::currentTimeMillis);
        var pipeline = new Pipeline(camera, new Cropper(config.cropRectangles()), detector, notifier);
        Duration frequency = Duration.ofSeconds(config.camFrequencySeconds());

        logger.info("whosthat started (detector={}, trigger={})", config.detector(), config.triggerType());

        if (config.motionMode()) {
            var motionTrigger = new MotionTrigger(camera, new MotionGate(frequency, Duration.ofSeconds(60)),
                    pipeline::runOnce, System::currentTimeMillis, Duration.ofSeconds(5));
            // The server watchdog restarts the container when its log goes silent, so keep this line coming.
            Executors.newSingleThreadScheduledExecutor().scheduleAtFixedRate(
                    () -> logger.info("Motion stream alive: {} events in the last minute",
                            motionTrigger.takeEventCount()),
                    1, 1, TimeUnit.MINUTES);
            try {
                motionTrigger.run();
            } catch (Throwable t) {
                // MotionTrigger lets Errors propagate; exit so Docker restarts us instead of the liveness
                // line above masking a dead trigger.
                logger.error("Motion trigger died, exiting", t);
                System.exit(1);
            }
            logger.error("Motion loop ended unexpectedly");
            System.exit(1);
        } else {
            new PollingTrigger(pipeline::runOnce, frequency).start(); // non-daemon executor keeps the JVM alive
        }
    }
}
