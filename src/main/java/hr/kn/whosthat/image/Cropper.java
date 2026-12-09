package hr.kn.whosthat.image;

import hr.kn.whosthat.CropRect;
import org.opencv.core.Mat;
import org.opencv.core.MatOfByte;
import org.opencv.core.Point;
import org.opencv.core.Scalar;
import org.opencv.imgcodecs.Imgcodecs;
import org.opencv.imgproc.Imgproc;

import java.util.List;

/** Blacks out configured rectangles in a JPEG. Rectangles may be reversed or extend past the image; OpenCV clips them. */
public class Cropper {

    private final List<CropRect> rects;

    public Cropper(List<CropRect> rects) {
        this.rects = List.copyOf(rects);
    }

    public byte[] blackOut(byte[] jpeg) {
        if (rects.isEmpty()) {
            return jpeg;
        }
        Mat mat = Images.decode(jpeg);
        MatOfByte out = new MatOfByte();
        try {
            Scalar black = new Scalar(0, 0, 0);
            for (CropRect r : rects) {
                Imgproc.rectangle(mat, new Point(r.x1(), r.y1()), new Point(r.x2(), r.y2()), black, -1);
            }
            if (!Imgcodecs.imencode(".jpg", mat, out)) {
                throw new IllegalStateException("JPEG encoding failed");
            }
            return out.toArray();
        } finally {
            mat.release();
            out.release();
        }
    }
}
