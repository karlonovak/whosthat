package hr.kn.whosthat.image;

import org.opencv.core.Mat;
import org.opencv.core.MatOfByte;
import org.opencv.imgcodecs.Imgcodecs;

public final class Images {

    private static boolean loaded;

    private Images() {
    }

    /** Loads the OpenCV native library once; safe to call repeatedly. */
    public static synchronized void loadOpenCv() {
        if (!loaded) {
            nu.pattern.OpenCV.loadLocally();
            loaded = true;
        }
    }

    /** Decodes a JPEG into a BGR Mat. The caller must release the result. */
    public static Mat decode(byte[] jpeg) {
        if (jpeg == null || jpeg.length == 0) {
            throw new IllegalArgumentException("Not an image (0 bytes)");
        }
        MatOfByte buf = new MatOfByte(jpeg);
        Mat mat = null;
        try {
            mat = Imgcodecs.imdecode(buf, Imgcodecs.IMREAD_COLOR);
            if (mat.empty()) {
                throw new IllegalArgumentException("Not an image (" + jpeg.length + " bytes)");
            }
            Mat result = mat;
            mat = null;
            return result;
        } finally {
            buf.release();
            if (mat != null) {
                mat.release();
            }
        }
    }
}
