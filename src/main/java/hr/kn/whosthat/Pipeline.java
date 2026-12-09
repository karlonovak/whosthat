package hr.kn.whosthat;

import hr.kn.whosthat.camera.Camera;
import hr.kn.whosthat.detect.PeopleDetector;
import hr.kn.whosthat.image.Cropper;
import hr.kn.whosthat.notify.Notifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Locale;

/** One detection cycle: snapshot, black out private areas, detect, notify with the uncropped snapshot. */
public class Pipeline {

    private static final Logger logger = LoggerFactory.getLogger(Pipeline.class);

    private final Camera camera;
    private final Cropper cropper;
    private final PeopleDetector detector;
    private final Notifier notifier;

    public Pipeline(Camera camera, Cropper cropper, PeopleDetector detector, Notifier notifier) {
        this.camera = camera;
        this.cropper = cropper;
        this.detector = detector;
        this.notifier = notifier;
    }

    /**
     * Runs one cycle. Returns true only if a person was found and the notification went out. Never throws an
     * Exception; Errors (e.g. OutOfMemoryError, missing native library) are deliberately not caught so a broken
     * process fails loudly instead of looping on a corrupt state.
     */
    public boolean runOnce() {
        try {
            long start = System.currentTimeMillis();
            byte[] snapshot = camera.snapshot();
            logger.info("Image size in bytes is {}", snapshot.length);
            var detection = detector.detect(cropper.blackOut(snapshot));
            logger.info("Processing took {}ms", System.currentTimeMillis() - start);
            if (detection.personFound()) {
                notifier.send(snapshot, String.format(Locale.ROOT, "A person! %.2f%% sure.", detection.confidence() * 100));
                return true;
            }
        } catch (Exception e) {
            logger.error("Detection failed", e);
        }
        return false;
    }
}
