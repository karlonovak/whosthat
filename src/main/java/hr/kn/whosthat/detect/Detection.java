package hr.kn.whosthat.detect;

public record Detection(boolean personFound, float confidence) {

    private static final Detection NONE = new Detection(false, 0f);

    public static Detection none() {
        return NONE;
    }
}
