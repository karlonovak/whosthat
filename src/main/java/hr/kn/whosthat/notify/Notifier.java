package hr.kn.whosthat.notify;

public interface Notifier {

    /** Sends a JPEG with a caption. Throws an unchecked exception on failure. */
    void send(byte[] jpeg, String caption);
}
