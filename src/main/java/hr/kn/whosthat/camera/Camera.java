package hr.kn.whosthat.camera;

import java.io.IOException;
import java.util.function.Consumer;

public interface Camera {

    byte[] snapshot() throws IOException;

    /**
     * Blocks, calling {@code onLine} per line of the motion stream. Returns when the server closes the stream and
     * throws {@link java.net.SocketTimeoutException} after the idle timeout without data.
     */
    void streamMotion(Consumer<String> onLine) throws IOException;
}
