package hr.kn.whosthat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ConfigTest {

    private static Map<String, String> minimal() {
        Map<String, String> env = new HashMap<>();
        env.put("TRIGGER_TYPE", "motion");
        env.put("MOTION_ADDRESS", "http://cam/alert");
        env.put("CAM_ADDRESS", "http://cam/pic");
        env.put("TELEGRAM_TOKEN", "t");
        env.put("TELEGRAM_CHAT_ID", "-1001234567890");
        return env;
    }

    @Test
    void defaults() {
        Config c = Config.fromEnv(minimal());
        assertThat(c.triggerType()).isEqualTo("motion");
        assertThat(c.motionAddress()).isEqualTo("http://cam/alert");
        assertThat(c.camAddress()).isEqualTo("http://cam/pic");
        assertThat(c.camUser()).isEmpty();
        assertThat(c.camPass()).isEmpty();
        assertThat(c.camFrequencySeconds()).isEqualTo(5);
        assertThat(c.cropRectangles()).isEmpty();
        assertThat(c.detector()).isEqualTo("yolov3");
        assertThat(c.yoloWeights()).isEqualTo("/models/yolov3.weights");
        assertThat(c.yoloConfig()).isEqualTo("/models/yolov3.cfg");
        assertThat(c.yoloModel()).isEqualTo("/models/yolo11m.onnx");
        assertThat(c.yoloModelSize()).isEqualTo(640);
        assertThat(c.detectionThreshold()).isEqualTo(0.5f);
        assertThat(c.telegramToken()).isEqualTo("t");
        assertThat(c.telegramChatId()).isEqualTo(-1001234567890L);
        assertThat(c.telegramThresholdSeconds()).isEqualTo(60);
        assertThat(c.motionMode()).isTrue();
    }

    @Test
    void missingMandatoryNamesVariable() {
        for (String name : List.of("TRIGGER_TYPE", "CAM_ADDRESS", "TELEGRAM_TOKEN", "TELEGRAM_CHAT_ID")) {
            Map<String, String> env = minimal();
            env.remove(name);
            assertThatThrownBy(() -> Config.fromEnv(env))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining(name);
        }
    }

    @Test
    void blankMandatoryCountsAsMissing() {
        Map<String, String> env = minimal();
        env.put("TELEGRAM_TOKEN", "  ");
        assertThatThrownBy(() -> Config.fromEnv(env)).hasMessageContaining("TELEGRAM_TOKEN");
    }

    @Test
    void motionAddressRequiredOnlyInMotionMode() {
        Map<String, String> env = minimal();
        env.put("TRIGGER_TYPE", "scheduled");
        env.remove("MOTION_ADDRESS");
        assertThat(Config.fromEnv(env).motionMode()).isFalse();

        Map<String, String> motion = minimal();
        motion.remove("MOTION_ADDRESS");
        assertThatThrownBy(() -> Config.fromEnv(motion))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("MOTION_ADDRESS");
    }

    @Test
    void parsesCropRectangles() {
        Map<String, String> env = minimal();
        env.put("CAM_CROP_RECTANGLES", "1980x0,2688x480_2400x0,2688x1520");
        assertThat(Config.fromEnv(env).cropRectangles())
                .containsExactly(new CropRect(1980, 0, 2688, 480), new CropRect(2400, 0, 2688, 1520));
    }

    @Test
    void emptyCropRectanglesMeansNone() {
        for (String v : List.of("", "  ")) {
            Map<String, String> env = minimal();
            env.put("CAM_CROP_RECTANGLES", v);
            assertThat(Config.fromEnv(env).cropRectangles()).isEmpty();
        }
    }

    @Test
    void malformedCropRectanglesFailsFast() {
        for (String v : List.of("1980x0", "axb,cxd", "1x2,3")) {
            Map<String, String> env = minimal();
            env.put("CAM_CROP_RECTANGLES", v);
            assertThatThrownBy(() -> Config.fromEnv(env))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("CAM_CROP_RECTANGLES");
        }
    }

    @Test
    void nonNumericNumbersNameVariable() {
        Map<String, String> env = minimal();
        env.put("CAM_FREQUENCY_IN_S", "soon");
        assertThatThrownBy(() -> Config.fromEnv(env))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("CAM_FREQUENCY_IN_S");
    }

    @Test
    void valuesAreTrimmed() {
        Map<String, String> env = minimal();
        env.put("CAM_FREQUENCY_IN_S", " 7 ");
        env.put("TELEGRAM_TOKEN", "t \r");
        Config c = Config.fromEnv(env);
        assertThat(c.camFrequencySeconds()).isEqualTo(7);
        assertThat(c.telegramToken()).isEqualTo("t");
    }
}
