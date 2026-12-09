package hr.kn.whosthat.detect;

import hr.kn.whosthat.Config;

public final class Detectors {

    private Detectors() {
    }

    public static PeopleDetector create(Config c) {
        return switch (c.detector()) {
            case "yolov3" -> new Yolo3Detector(c.yoloConfig(), c.yoloWeights());
            case "onnx" -> new OnnxYoloDetector(c.yoloModel(), c.yoloModelSize(), c.detectionThreshold());
            default -> throw new IllegalArgumentException(
                    "Unknown DETECTOR '" + c.detector() + "', expected yolov3 or onnx");
        };
    }
}
