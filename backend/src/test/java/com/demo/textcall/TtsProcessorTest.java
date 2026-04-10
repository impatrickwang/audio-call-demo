package com.demo.textcall;

import com.demo.textcall.core.ConversationGateway;
import com.demo.textcall.core.TtsProcessor;
import com.demo.textcall.observability.MetricsStore;
import com.demo.textcall.observability.ObservabilityService;
import com.demo.textcall.observability.TraceStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class TtsProcessorTest {

    private final ScheduledExecutorService executor = Executors.newScheduledThreadPool(2);

    @AfterEach
    void tearDown() {
        executor.shutdownNow();
    }

    @Test
    void markTextCompleted_waitsUntilCycleBoundaryBeforeEnding() throws InterruptedException {
        CapturingGateway gateway = new CapturingGateway();
        TtsProcessor tts = createProcessor(gateway, buildVadFrames(15), new CountDownLatch(1));

        tts.onTextDelta("hello");
        assertTrue(gateway.awaitBinaryFrames(1, 1, TimeUnit.SECONDS), "first chunk should arrive");

        tts.markTextCompleted();

        assertFalse(gateway.awaitMessageType("tts.ended", 30, TimeUnit.MILLISECONDS),
                "should not end mid-cycle");
        assertTrue(gateway.awaitBinaryFrames(2, 1, TimeUnit.SECONDS), "second chunk should arrive");
        assertTrue(gateway.awaitMessageType("tts.ended", 1, TimeUnit.SECONDS),
                "should end after completing the cycle");
        assertEquals(2, gateway.binaryFrames.size(), "should send exactly one full cycle");
    }

    @Test
    void stopTrue_interruptsImmediatelyWithoutWaitingForCycleBoundary() throws InterruptedException {
        CapturingGateway gateway = new CapturingGateway();
        CountDownLatch finishedLatch = new CountDownLatch(1);
        TtsProcessor tts = createProcessor(gateway, buildVadFrames(25), finishedLatch);

        tts.onTextDelta("hello");
        assertTrue(gateway.awaitBinaryFrames(1, 1, TimeUnit.SECONDS), "first chunk should arrive");

        tts.stop(true);

        assertTrue(finishedLatch.await(1, TimeUnit.SECONDS), "interrupt should finish immediately");
        assertTrue(gateway.awaitMessageType("tts.interrupted", 1, TimeUnit.SECONDS),
                "interrupt event should be emitted");

        int framesAtStop = gateway.binaryFrames.size();
        Thread.sleep(220);
        assertEquals(framesAtStop, gateway.binaryFrames.size(),
                "no additional audio frames should be sent after interrupt");
    }

    private TtsProcessor createProcessor(CapturingGateway gateway, List<byte[]> vadFrames, CountDownLatch finishedLatch) {
        ObservabilityService observability = new ObservabilityService(new TraceStore(), new MetricsStore(10000L), gateway);
        AtomicInteger finishedCount = new AtomicInteger(0);
        return new TtsProcessor(
                "sess_test",
                "resp_test",
                "turn_test",
                "trace-turn_test",
                "agent_test",
                System.currentTimeMillis() - 500L,  // vadEndTs: 500ms before now
                gateway,
                observability,
                executor,
                () -> 0L,
                () -> 80L,
                () -> 50,
                () -> 10,
                () -> 0L,
                vadFrames,
                tts -> {
                    finishedCount.incrementAndGet();
                    finishedLatch.countDown();
                }
        );
    }

    private List<byte[]> buildVadFrames(int frameCount) {
        List<byte[]> frames = new ArrayList<>();
        for (int i = 0; i < frameCount; i++) {
            byte[] frame = new byte[960];
            frame[0] = (byte) i;
            frames.add(frame);
        }
        return frames;
    }

    private static final class CapturingGateway extends ConversationGateway {
        private final List<byte[]> binaryFrames = new CopyOnWriteArrayList<>();
        private final List<String> messageTypes = new CopyOnWriteArrayList<>();

        @Override
        public void pushMessage(String sessionId, Object payload) {
            if (payload instanceof Map<?, ?> map) {
                Object type = map.get("type");
                if (type instanceof String typeText) {
                    messageTypes.add(typeText);
                }
            }
        }

        @Override
        public void pushBinary(String sessionId, byte[] data) {
            binaryFrames.add(data);
        }

        private boolean awaitBinaryFrames(int expected, long timeout, TimeUnit unit) throws InterruptedException {
            long deadline = System.nanoTime() + unit.toNanos(timeout);
            while (System.nanoTime() < deadline) {
                if (binaryFrames.size() >= expected) return true;
                Thread.sleep(10);
            }
            return binaryFrames.size() >= expected;
        }

        private boolean awaitMessageType(String expected, long timeout, TimeUnit unit) throws InterruptedException {
            long deadline = System.nanoTime() + unit.toNanos(timeout);
            while (System.nanoTime() < deadline) {
                if (messageTypes.contains(expected)) return true;
                Thread.sleep(10);
            }
            return messageTypes.contains(expected);
        }
    }
}
