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
}
