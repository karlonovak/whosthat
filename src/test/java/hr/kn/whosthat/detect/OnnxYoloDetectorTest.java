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
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class OnnxYoloDetectorTest {

    private static OnnxYoloDetector detector;

    @BeforeAll
    static void load() {
        Images.loadOpenCv();
        assumeTrue(Files.exists(Path.of("models/yolo11m.onnx")));
        detector = new OnnxYoloDetector("models/yolo11m.onnx", 640, 0.5f);
    }

    @Test
    void detectsPersonInPedestrians() throws IOException {
        byte[] jpeg = Files.readAllBytes(Path.of("src/test/resources/pedestrians.jpg"));
        Detection d = detector.detect(jpeg);
        assertThat(d.personFound()).isTrue();
        assertThat(d.confidence()).isGreaterThan(0.5f).isLessThanOrEqualTo(1f);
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
    }

    @Test
    void letterboxKeepsAspectRatio() {
        Mat src = new Mat(1520, 2688, CvType.CV_8UC3, new Scalar(0, 0, 0));
        Mat out = OnnxYoloDetector.letterbox(src, 640);
        assertThat(out.rows()).isEqualTo(640);
        assertThat(out.cols()).isEqualTo(640);
        // 2688x1520 scaled by 640/2688 -> 640x362, centred: top pad (640-362)/2 = 139
        assertThat(out.get(100, 320)).containsExactly(114, 114, 114);
        assertThat(out.get(139, 320)).containsExactly(0, 0, 0);
        assertThat(out.get(139 + 361, 320)).containsExactly(0, 0, 0);
        assertThat(out.get(139 + 362 + 5, 320)).containsExactly(114, 114, 114);
        src.release();
        out.release();
    }
}
