package hr.kn.whosthat;

import hr.kn.whosthat.camera.Camera;
import hr.kn.whosthat.detect.Detection;
import hr.kn.whosthat.detect.PeopleDetector;
import hr.kn.whosthat.image.Cropper;
import hr.kn.whosthat.image.Images;
import hr.kn.whosthat.notify.Notifier;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.opencv.core.CvType;
import org.opencv.core.Mat;
import org.opencv.core.MatOfByte;
import org.opencv.core.Scalar;
import org.opencv.imgcodecs.Imgcodecs;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;

class PipelineTest {

    @BeforeAll
    static void loadNatives() {
        Images.loadOpenCv();
    }

    private static class StubCamera implements Camera {
        final byte[] snap;
        final IOException failure;

        StubCamera(byte[] snap) {
            this.snap = snap;
            this.failure = null;
        }

        StubCamera(IOException failure) {
            this.snap = null;
            this.failure = failure;
        }

        @Override
        public byte[] snapshot() throws IOException {
            if (failure != null) {
                throw failure;
            }
            return snap;
        }

        @Override
        public void streamMotion(Consumer<String> onLine) {
        }
    }

    private static class RecordingDetector implements PeopleDetector {
        final List<byte[]> received = new ArrayList<>();
        final Detection result;

        RecordingDetector(Detection result) {
            this.result = result;
        }

        @Override
        public Detection detect(byte[] jpeg) {
            received.add(jpeg);
            return result;
        }
    }

    private static class RecordingNotifier implements Notifier {
        final List<byte[]> photos = new ArrayList<>();
        final List<String> captions = new ArrayList<>();
        boolean fail;

        @Override
        public void send(byte[] jpeg, String caption) {
            if (fail) {
                throw new IllegalStateException("telegram down");
            }
            photos.add(jpeg);
            captions.add(caption);
        }
    }

    private static final Cropper NO_CROP = new Cropper(List.of());

    private static byte[] whiteJpeg() {
        Mat mat = new Mat(100, 200, CvType.CV_8UC3, new Scalar(255, 255, 255));
        MatOfByte out = new MatOfByte();
        try {
            Imgcodecs.imencode(".jpg", mat, out);
            return out.toArray();
        } finally {
            mat.release();
            out.release();
        }
    }

    @Test
    void personFoundSendsUncroppedSnapshotWithCaption() {
        var snap = new byte[]{1, 2, 3};
        var detector = new RecordingDetector(new Detection(true, 0.87123f));
        var notifier = new RecordingNotifier();

        boolean result = new Pipeline(new StubCamera(snap), NO_CROP, detector, notifier).runOnce();

        assertThat(result).isTrue();
        assertThat(notifier.photos).containsExactly(snap);
        assertThat(notifier.captions).containsExactly("A person! 87.12% sure.");
    }

    @Test
    void cropsBeforeDetecting() {
        var snap = whiteJpeg();
        var detector = new RecordingDetector(new Detection(true, 0.9f));
        var notifier = new RecordingNotifier();
        var cropper = new Cropper(List.of(new CropRect(0, 0, 50, 50)));

        new Pipeline(new StubCamera(snap), cropper, detector, notifier).runOnce();

        assertThat(detector.received).hasSize(1);
        assertThat(detector.received.get(0)).isNotEqualTo(snap);
        assertThat(notifier.photos).hasSize(1);
        assertThat(notifier.photos.get(0)).isEqualTo(snap);
    }

    @Test
    void noPersonSendsNothing() {
        var notifier = new RecordingNotifier();

        boolean result = new Pipeline(new StubCamera(new byte[]{1}), NO_CROP,
                new RecordingDetector(Detection.none()), notifier).runOnce();

        assertThat(result).isFalse();
        assertThat(notifier.photos).isEmpty();
    }

    @Test
    void garbageSnapshotIsLoggedNotThrown() {
        var notifier = new RecordingNotifier();
        var detector = new RecordingDetector(new Detection(true, 0.9f));
        var cropper = new Cropper(List.of(new CropRect(0, 0, 10, 10)));

        boolean result = new Pipeline(new StubCamera("<html>".getBytes()), cropper, detector, notifier).runOnce();

        assertThat(result).isFalse();
        assertThat(detector.received).isEmpty();
        assertThat(notifier.photos).isEmpty();
    }

    @Test
    void cameraIOExceptionReturnsFalse() {
        var notifier = new RecordingNotifier();

        boolean result = new Pipeline(new StubCamera(new IOException("refused")), NO_CROP,
                new RecordingDetector(new Detection(true, 0.9f)), notifier).runOnce();

        assertThat(result).isFalse();
        assertThat(notifier.photos).isEmpty();
    }

    @Test
    void notifierFailureReturnsFalse() {
        var notifier = new RecordingNotifier();
        notifier.fail = true;

        boolean result = new Pipeline(new StubCamera(new byte[]{1}), NO_CROP,
                new RecordingDetector(new Detection(true, 0.9f)), notifier).runOnce();

        assertThat(result).isFalse();
    }
}
