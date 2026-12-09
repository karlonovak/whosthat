package hr.kn.whosthat.detect;

import hr.kn.whosthat.image.Images;
import org.opencv.core.Core;
import org.opencv.core.Mat;
import org.opencv.core.Scalar;
import org.opencv.core.Size;
import org.opencv.dnn.Dnn;
import org.opencv.dnn.Net;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;

public class Yolo3Detector implements PeopleDetector {

    private static final Logger log = LoggerFactory.getLogger(Yolo3Detector.class);
    private static final float THRESHOLD = 0.85f;
    private static final int PERSON_CLASS = 0;

    private final Net net;
    private final List<String> outBlobNames;

    public Yolo3Detector(String cfgPath, String weightsPath) {
        Images.loadOpenCv();
        this.net = Dnn.readNetFromDarknet(cfgPath, weightsPath);
        this.outBlobNames = outputNames(net);
    }

    private static List<String> outputNames(Net net) {
        List<String> layerNames = net.getLayerNames();
        List<String> names = new ArrayList<>();
        for (int idx : net.getUnconnectedOutLayers().toList()) {
            names.add(layerNames.get(idx - 1)); // indices are 1-based
        }
        return names;
    }

    @Override
    public synchronized Detection detect(byte[] jpeg) {
        Mat frame = Images.decode(jpeg);
        Mat blob = null;
        List<Mat> outputs = new ArrayList<>();
        try {
            blob = Dnn.blobFromImage(frame, 0.00392, new Size(608, 608), new Scalar(0), true, false);
            net.setInput(blob);
            net.forward(outputs, outBlobNames);

            float best = 0f;
            boolean found = false;
            for (Mat level : outputs) {
                for (int j = 0; j < level.rows(); j++) {
                    Mat row = level.row(j);
                    Mat scores = row.colRange(5, level.cols());
                    Core.MinMaxLocResult mm = Core.minMaxLoc(scores);
                    row.release();
                    scores.release();
                    float score = (float) mm.maxVal;
                    if ((int) mm.maxLoc.x == PERSON_CLASS && score > THRESHOLD) {
                        found = true;
                        best = Math.max(best, score);
                    }
                }
            }
            if (!found) {
                return Detection.none();
            }
            log.info("Person detected!");
            return new Detection(true, best);
        } finally {
            frame.release();
            if (blob != null) {
                blob.release();
            }
            outputs.forEach(Mat::release);
        }
    }
}
