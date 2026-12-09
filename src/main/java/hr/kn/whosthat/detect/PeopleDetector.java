package hr.kn.whosthat.detect;

public interface PeopleDetector {

    /** @throws IllegalArgumentException if the bytes are not a decodable image */
    Detection detect(byte[] jpeg);
}
