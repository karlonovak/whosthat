package hr.kn.whosthat.detect;

import hr.kn.whosthat.image.Images;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.opencv.core.CvType;
import org.opencv.core.Mat;
import org.opencv.core.MatOfByte;
import org.opencv.core.Scalar;
import org.opencv.imgcodecs.Imgcodecs;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class Yolo3DetectorTest {

    private static Yolo3Detector detector;

    @BeforeAll
    static void load() {
        Images.loadOpenCv();
        assumeTrue(Files.exists(Path.of("models/yolov3.weights")));
        detector = new Yolo3Detector("models/yolov3.cfg", "models/yolov3.weights");
    }

    @Test
    void detectsPersonInPedestrians() throws IOException {
        byte[] jpeg = Files.readAllBytes(Path.of("src/test/resources/pedestrians.jpg"));
        Detection d = detector.detect(jpeg);
        assertThat(d.personFound()).isTrue();
        assertThat(d.confidence()).isGreaterThan(0.85f).isLessThanOrEqualTo(1f);
    }

    @Test
    void noPersonInBlankImage() {
        Mat mat = new Mat(480, 640, CvType.CV_8UC3, new Scalar(128, 128, 128));
        MatOfByte out = new MatOfByte();
        Imgcodecs.imencode(".jpg", mat, out);
        Detection d = detector.detect(out.toArray());
        mat.release();
        out.release();
        assertThat(d.personFound()).isFalse();
        assertThat(d).isEqualTo(Detection.none());
    }

    @Test
    void garbageThrows() {
        assertThatThrownBy(() -> detector.detect(new byte[] {1, 2, 3}))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
