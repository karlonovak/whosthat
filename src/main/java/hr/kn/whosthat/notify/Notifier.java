package hr.kn.whosthat.notify;

public interface Notifier {

    /** Sends a JPEG with a caption. Network/IO failures throw an unchecked exception; an API-level rejection is logged, not thrown. */
    void send(byte[] jpeg, String caption);
}
