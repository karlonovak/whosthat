package hr.kn.whosthat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public record Config(
        String triggerType,
        String motionAddress,
        String camAddress,
        String camUser,
        String camPass,
        int camFrequencySeconds,
        List<CropRect> cropRectangles,
        String detector,
        String yoloWeights,
        String yoloConfig,
        String yoloModel,
        int yoloModelSize,
        float detectionThreshold,
        String telegramToken,
        long telegramChatId,
        int telegramThresholdSeconds) {

    public boolean motionMode() {
        return "motion".equals(triggerType);
    }

    public static Config fromEnv(Map<String, String> env) {
        String triggerType = mandatory(env, "TRIGGER_TYPE");
        String motionAddress = "motion".equals(triggerType)
                ? mandatory(env, "MOTION_ADDRESS")
                : optional(env, "MOTION_ADDRESS", "");
        return new Config(
                triggerType,
                motionAddress,
                mandatory(env, "CAM_ADDRESS"),
                optional(env, "CAM_USER", ""),
                optional(env, "CAM_PASS", ""),
                parseInt(env, "CAM_FREQUENCY_IN_S", 5),
                parseCropRectangles(optional(env, "CAM_CROP_RECTANGLES", "")),
                optional(env, "DETECTOR", "yolov3"),
                optional(env, "YOLO_WEIGHTS", "/models/yolov3.weights"),
                optional(env, "YOLO_CONFIG", "/models/yolov3.cfg"),
                optional(env, "YOLO_MODEL", "/models/yolo11m.onnx"),
                parseInt(env, "YOLO_MODEL_SIZE", 640),
                parseFloat(env, "DETECTION_THRESHOLD", 0.5f),
                mandatory(env, "TELEGRAM_TOKEN"),
                parseLong(mandatory(env, "TELEGRAM_CHAT_ID"), "TELEGRAM_CHAT_ID"),
                parseInt(env, "TELEGRAM_NOTIFICATION_THRESHOLD_IN_S", 60));
    }

    private static String value(Map<String, String> env, String name) {
        String v = env.get(name);
        if (v == null) {
            return null;
        }
        v = v.strip();
        return v.isEmpty() ? null : v;
    }

    private static String mandatory(Map<String, String> env, String name) {
        String v = value(env, name);
        if (v == null) {
            throw new IllegalArgumentException("Missing mandatory environment variable " + name);
        }
        return v;
    }

    private static String optional(Map<String, String> env, String name, String def) {
        String v = value(env, name);
        return v == null ? def : v;
    }

    private static int parseInt(Map<String, String> env, String name, int def) {
        String v = value(env, name);
        if (v == null) {
            return def;
        }
        try {
            return Integer.parseInt(v);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Environment variable " + name + " is not an integer: " + v);
        }
    }

    private static long parseLong(String v, String name) {
        try {
            return Long.parseLong(v);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Environment variable " + name + " is not an integer: " + v);
        }
    }

    private static float parseFloat(Map<String, String> env, String name, float def) {
        String v = value(env, name);
        if (v == null) {
            return def;
        }
        try {
            return Float.parseFloat(v);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Environment variable " + name + " is not a number: " + v);
        }
    }

    /** Format: {@code x1xy1,x2xy2_x1xy1,x2xy2}; rectangles separated by '_', corners by ','. */
    private static List<CropRect> parseCropRectangles(String spec) {
        List<CropRect> rects = new ArrayList<>();
        if (spec.isEmpty()) {
            return rects;
        }
        for (String rect : spec.split("_", -1)) {
            String[] corners = rect.split(",", -1);
            if (corners.length != 2) {
                throw badCrop(spec);
            }
            int[] a = parsePoint(corners[0], spec);
            int[] b = parsePoint(corners[1], spec);
            rects.add(new CropRect(a[0], a[1], b[0], b[1]));
        }
        return List.copyOf(rects);
    }

    private static int[] parsePoint(String point, String spec) {
        String[] xy = point.strip().split("x", -1);
        if (xy.length != 2) {
            throw badCrop(spec);
        }
        try {
            return new int[] {Integer.parseInt(xy[0].strip()), Integer.parseInt(xy[1].strip())};
        } catch (NumberFormatException e) {
            throw badCrop(spec);
        }
    }

    private static IllegalArgumentException badCrop(String spec) {
        return new IllegalArgumentException(
                "Malformed CAM_CROP_RECTANGLES '" + spec + "', expected e.g. 1980x0,2688x480_2400x0,2688x1520");
    }
}
