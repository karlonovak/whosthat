package hr.kn.whosthat.detect;

import hr.kn.whosthat.Config;

import java.nio.file.Files;
import java.nio.file.Path;

public final class Detectors {

    private Detectors() {
    }

    /** Fails fast with the variable name when a model file the selected detector needs is missing. */
    public static void requireModelFiles(Config c) {
        switch (c.detector()) {
            case "yolov3" -> {
                requireReadable("YOLO_WEIGHTS", c.yoloWeights());
                requireReadable("YOLO_CONFIG", c.yoloConfig());
            }
            case "onnx" -> requireReadable("YOLO_MODEL", c.yoloModel());
            default -> {
            }
        }
    }

    private static void requireReadable(String variable, String path) {
        if (!Files.isReadable(Path.of(path))) {
            throw new IllegalArgumentException(variable + "=" + path + " not found");
        }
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
