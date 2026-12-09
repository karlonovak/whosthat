package hr.kn.whosthat.trigger;

import hr.kn.whosthat.camera.Camera;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

class MotionTriggerTest {

    private static final String VMD = "<eventType>VMD</eventType>";

    /** Each streamMotion call runs the next script step; the last step repeats. */
    private interface Step {
        void run(Consumer<String> onLine) throws IOException, InterruptedException;
    }

    private static class ScriptedCamera implements Camera {
        private final List<Step> steps;
        final AtomicInteger calls = new AtomicInteger();

        ScriptedCamera(Step... steps) {
            this.steps = List.of(steps);
        }

        @Override
        public byte[] snapshot() {
            throw new UnsupportedOperationException();
        }

        @Override
        public void streamMotion(Consumer<String> onLine) throws IOException {
            var step = steps.get(Math.min(calls.getAndIncrement(), steps.size() - 1));
            try {
                step.run(onLine);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private static Step lines(String... ls) {
        return onLine -> {
            for (var l : ls) {
                onLine.accept(l);
            }
        };
    }

    /** Sends the lines, then counts the latch down and blocks. */
    private static Step lines(String l1, String l2, CountDownLatch done) {
        return onLine -> {
            onLine.accept(l1);
            onLine.accept(l2);
            done.countDown();
            BLOCK.run(onLine);
        };
    }

    private static final Step BLOCK = onLine -> new CountDownLatch(1).await();

    private final List<Thread> threads = new ArrayList<>();

    @AfterEach
    void stop() throws InterruptedException {
        for (var t : threads) {
            t.interrupt();
            t.join(5000);
        }
    }

    private MotionTrigger trigger(Camera camera, BooleanSupplier detection) {
        // gate with zero interval: every VMD line is eligible
        return new MotionTrigger(camera, new MotionGate(Duration.ZERO, Duration.ZERO), detection,
                System::currentTimeMillis, Duration.ofMillis(10));
    }

    private Thread start(MotionTrigger trigger, AtomicReference<Throwable> thrown) {
        var t = new Thread(trigger::run, "trigger-test");
        t.setUncaughtExceptionHandler((th, e) -> thrown.set(e));
        t.setDaemon(true);
        threads.add(t);
        t.start();
        return t;
    }

    private static void await(CountDownLatch l) throws InterruptedException {
        assertTrue(l.await(10, TimeUnit.SECONDS), "timed out");
    }

    @Test
    void vmdLineRunsDetectionOtherLinesDont() throws Exception {
        var detections = new AtomicInteger();
        var done = new CountDownLatch(1);
        var camera = new ScriptedCamera(lines("heartbeat", VMD, done));
        var trigger = trigger(camera, () -> {
            detections.incrementAndGet();
            return false;
        });
        start(trigger, new AtomicReference<>());
        await(done);

        assertEquals(1, detections.get());
        assertEquals(2, trigger.takeEventCount());
        assertEquals(0, trigger.takeEventCount());
    }

    @Test
    void reconnectsAfterStreamEnds() throws Exception {
        var third = new CountDownLatch(1);
        var camera = new ScriptedCamera(
                onLine -> { },
                onLine -> { throw new SocketTimeoutException("idle"); },
                onLine -> {
                    third.countDown();
                    BLOCK.run(onLine);
                });
        start(trigger(camera, () -> false), new AtomicReference<>());
        await(third);

        assertEquals(3, camera.calls.get());
    }

    @Test
    void keepsReconnectingWhenCameraRefuses() throws Exception {
        var camera = new ScriptedCamera(onLine -> { throw new IOException("401"); });
        var t = start(trigger(camera, () -> false), new AtomicReference<>());

        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (camera.calls.get() < 5 && System.nanoTime() < deadline) {
            Thread.sleep(5);
        }
        assertTrue(camera.calls.get() >= 5);
        assertTrue(t.isAlive());
    }

    @Test
    void detectionExceptionDoesNotKillLoop() throws Exception {
        var detections = new AtomicInteger();
        var second = new CountDownLatch(1);
        var camera = new ScriptedCamera(lines(VMD), lines(VMD));
        var trigger = trigger(camera, () -> {
            if (detections.incrementAndGet() == 1) {
                throw new RuntimeException("boom");
            }
            second.countDown();
            return false;
        });
        start(trigger, new AtomicReference<>());
        await(second);

        assertTrue(detections.get() >= 2);
    }

    @Test
    void detectionErrorEndsRun() throws Exception {
        var thrown = new AtomicReference<Throwable>();
        var camera = new ScriptedCamera(lines(VMD));
        var t = start(trigger(camera, () -> { throw new AssertionError("boom"); }), thrown);
        t.join(10_000);

        assertFalse(t.isAlive());
        assertInstanceOf(AssertionError.class, thrown.get());
        assertEquals("boom", thrown.get().getMessage());
    }
}
