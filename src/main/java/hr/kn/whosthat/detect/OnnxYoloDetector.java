package hr.kn.whosthat.detect;

import hr.kn.whosthat.image.Images;
import org.opencv.core.Core;
import org.opencv.core.CvType;
import org.opencv.core.Mat;
import org.opencv.core.Scalar;
import org.opencv.core.Size;
import org.opencv.dnn.Dnn;
import org.opencv.dnn.Net;
import org.opencv.imgproc.Imgproc;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** YOLOv8/YOLO11 ONNX detector: output [1, 4+80, N], person score is column 4 (class 0). No NMS needed. */
public class OnnxYoloDetector implements PeopleDetector {

    private static final Logger log = LoggerFactory.getLogger(OnnxYoloDetector.class);
    private static final int PERSON_SCORE_ROW = 4;

    private final Net net;
    private final int size;
    private final float threshold;

    public OnnxYoloDetector(String modelPath, int inputSize, float threshold) {
        Images.loadOpenCv();
        this.net = Dnn.readNetFromONNX(modelPath);
        this.size = inputSize;
        this.threshold = threshold;
    }

    static Mat letterbox(Mat src, int size) {
        double scale = (double) size / Math.max(src.cols(), src.rows());
        int w = (int) Math.round(src.cols() * scale);
        int h = (int) Math.round(src.rows() * scale);
        Mat resized = new Mat();
        Imgproc.resize(src, resized, new Size(w, h));
        Mat out = new Mat(size, size, CvType.CV_8UC3, new Scalar(114, 114, 114));
        Mat roi = out.submat((size - h) / 2, (size - h) / 2 + h, (size - w) / 2, (size - w) / 2 + w);
        resized.copyTo(roi);
        roi.release();
        resized.release();
        return out;
    }

    @Override
    public synchronized Detection detect(byte[] jpeg) {
        Mat frame = Images.decode(jpeg);
        Mat boxed = null;
        Mat blob = null;
        Mat output = null;
        Mat flat = null;
        Mat scores = null;
        try {
            boxed = letterbox(frame, size);
            blob = Dnn.blobFromImage(boxed, 1 / 255.0, new Size(size, size), new Scalar(0), true, false);
            net.setInput(blob);
            output = net.forward();
            // [1, 4+80, N] -> (4+80) x N; the person score is row 4, one value per candidate box
            flat = output.reshape(1, output.size(1));
            scores = flat.row(PERSON_SCORE_ROW);
            float best = (float) Core.minMaxLoc(scores).maxVal;
            if (best <= threshold) {
                return Detection.none();
            }
            log.info("Person detected!");
            return new Detection(true, best);
        } finally {
            frame.release();
            if (boxed != null) {
                boxed.release();
            }
            if (blob != null) {
                blob.release();
            }
            for (Mat m : new Mat[] {output, flat, scores}) {
                if (m != null) {
                    m.release();
                }
            }
        }
    }
}
