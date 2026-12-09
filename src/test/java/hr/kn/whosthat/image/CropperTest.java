package hr.kn.whosthat.image;

import hr.kn.whosthat.CropRect;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.opencv.core.CvType;
import org.opencv.core.Mat;
import org.opencv.core.MatOfByte;
import org.opencv.core.Scalar;
import org.opencv.imgcodecs.Imgcodecs;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CropperTest {

    @BeforeAll
    static void loadNatives() {
        Images.loadOpenCv();
    }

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

    private static double[] pixel(Mat mat, int x, int y) {
        return mat.get(y, x);
    }

    private static void assertDark(double[] p) {
        for (double c : p) {
            assertThat(c).isLessThan(20);
        }
    }

    private static void assertLight(double[] p) {
        for (double c : p) {
            assertThat(c).isGreaterThan(235);
        }
    }

    @Test
    void blacksOutRectangle() {
        byte[] result = new Cropper(List.of(new CropRect(10, 10, 50, 40))).blackOut(whiteJpeg());
        Mat mat = Images.decode(result);
        try {
            assertThat(mat.cols()).isEqualTo(200);
            assertThat(mat.rows()).isEqualTo(100);
            assertDark(pixel(mat, 30, 25));
            assertLight(pixel(mat, 100, 50));
        } finally {
            mat.release();
        }
    }

    @Test
    void reversedCornersWork() {
        byte[] result = new Cropper(List.of(new CropRect(50, 40, 10, 10))).blackOut(whiteJpeg());
        Mat mat = Images.decode(result);
        try {
            assertThat(mat.cols()).isEqualTo(200);
            assertThat(mat.rows()).isEqualTo(100);
            assertDark(pixel(mat, 30, 25));
            assertLight(pixel(mat, 100, 50));
        } finally {
            mat.release();
        }
    }

    @Test
    void outOfBoundsRectangleIsClipped() {
        byte[] result = new Cropper(List.of(new CropRect(150, 50, 400, 400))).blackOut(whiteJpeg());
        Mat mat = Images.decode(result);
        try {
            assertDark(pixel(mat, 190, 90));
            assertLight(pixel(mat, 100, 20));
        } finally {
            mat.release();
        }
    }

    @Test
    void noRectanglesReturnsInputUnchanged() {
        byte[] input = whiteJpeg();
        assertThat(new Cropper(List.of()).blackOut(input)).containsExactly(input);
    }

    @Test
    void garbageInputThrowsIllegalArgument() {
        assertThatThrownBy(() -> new Cropper(List.of(new CropRect(0, 0, 5, 5))).blackOut("<html>401</html>".getBytes()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Not an image");
    }

    @Test
    void emptyInputThrowsIllegalArgument() {
        assertThatThrownBy(() -> new Cropper(List.of(new CropRect(0, 0, 5, 5))).blackOut(new byte[0]))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Not an image");
    }
}
