package hr.kn.whosthat.detect;

import hr.kn.whosthat.Config;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DetectorsTest {

    @Test
    void unknownDetectorNamesVariable() {
        Config c = Config.fromEnv(Map.of("TRIGGER_TYPE", "poll", "CAM_ADDRESS", "http://cam",
                "TELEGRAM_TOKEN", "t", "TELEGRAM_CHAT_ID", "1", "DETECTOR", "foo"));
        assertThatThrownBy(() -> Detectors.create(c))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("DETECTOR");
    }

    private static Config config(String detector) {
        return Config.fromEnv(Map.of("TRIGGER_TYPE", "poll", "CAM_ADDRESS", "http://cam",
                "TELEGRAM_TOKEN", "t", "TELEGRAM_CHAT_ID", "1", "DETECTOR", detector,
                "YOLO_WEIGHTS", "/nonexistent/w.weights", "YOLO_CONFIG", "/nonexistent/c.cfg",
                "YOLO_MODEL", "/nonexistent/m.onnx"));
    }

    @Test
    void missingYoloWeightsNamesVariable() {
        assertThatThrownBy(() -> Detectors.requireModelFiles(config("yolov3")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("YOLO_WEIGHTS");
    }

    @Test
    void missingOnnxModelNamesVariable() {
        assertThatThrownBy(() -> Detectors.requireModelFiles(config("onnx")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("YOLO_MODEL");
    }
}
