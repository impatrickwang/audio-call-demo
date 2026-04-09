package com.demo.textcall.core;

import com.demo.textcall.observability.ObservabilityService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.ByteBuffer;
import java.util.List;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Simulates TTS (Text-to-Speech) output for a single response.
 *
 * <p>When the first text delta arrives, a timer is scheduled to start sending
 * binary PCM audio frames after ttsFirstAudioLatencyMs. Frames are sent every
 * ttsChunkIntervalMs and contain 9600 bytes (200ms at 24kHz 16-bit mono)
 * sourced cyclically from the current turn's VAD dump snapshot.
 *
 * <p>Frame format (backend → frontend):
 *   [4B big-endian: seqNum]
 *   [4B big-endian: serverTs low 32 bits]
 *   [9600B: PCM data]
 */
public class TtsProcessor {

    private static final Logger log = LoggerFactory.getLogger(TtsProcessor.class);

    /** Each input frame = 960 bytes = 20ms at 24kHz 16-bit mono */
    private static final int INPUT_FRAME_SIZE = 960;
    /** Duration of a single input frame in milliseconds */
    private static final int FRAME_DURATION_MS = 20;
    /** Binary header: 4B seqNum + 4B serverTs */
    private static final int HEADER_SIZE = 8;

    private final String sessionId;
    private final String responseId;
    private final String turnId;
    private final String traceId;
    private final String agentId;
    private final ConversationGateway gateway;
    private final ObservabilityService observability;
    private final ScheduledExecutorService executor;
    private final Supplier<Long> firstAudioLatencySupplier;
    private final Supplier<Long> chunkIntervalSupplier;
    private final Supplier<Integer> chunkDelayThresholdSupplier;
    private final Supplier<Integer> framesPerChunkSupplier;
    private final Supplier<Long> chunkIntervalJitterSupplier;
    private final List<byte[]> vadAudioFrames;
    private final Consumer<TtsProcessor> onFinished;

    private final long vadEndTs;

    // Mutable state
    private volatile long firstTextDeltaTs = -1;
    private volatile long firstChunkSentTs = -1;
    private volatile ScheduledFuture<?> startFuture;
    private volatile ScheduledFuture<?> sendFuture;
    private volatile boolean stopped = false;
    private volatile boolean bargeIn = false;
    private volatile boolean textCompleted = false;
    private volatile boolean hasChunkDelay = false;
    private volatile int maxChunkDelayMs = 0;
    private volatile long expectedNextChunkTs = -1;
    private final AtomicInteger chunksSent = new AtomicInteger(0);
    // In-time ratio tracking
    private int chunksTotal = 0;
    private int chunksInTime = 0;
    private long clientPlayheadMs = 0;

    public TtsProcessor(String sessionId, String responseId, String turnId, String traceId,
                        String agentId, long vadEndTs, ConversationGateway gateway,
                        ObservabilityService observability,
                        ScheduledExecutorService executor,
                        Supplier<Long> firstAudioLatencySupplier,
                        Supplier<Long> chunkIntervalSupplier,
                        Supplier<Integer> chunkDelayThresholdSupplier,
                        Supplier<Integer> framesPerChunkSupplier,
                        Supplier<Long> chunkIntervalJitterSupplier,
                        List<byte[]> vadAudioFrames,
                        Consumer<TtsProcessor> onFinished) {
        this.sessionId = sessionId;
        this.vadEndTs = vadEndTs;
        this.responseId = responseId;
        this.turnId = turnId;
        this.traceId = traceId;
        this.agentId = agentId;
        this.gateway = gateway;
        this.observability = observability;
        this.executor = executor;
        this.firstAudioLatencySupplier = firstAudioLatencySupplier;
        this.chunkIntervalSupplier = chunkIntervalSupplier;
        this.chunkDelayThresholdSupplier = chunkDelayThresholdSupplier;
        this.framesPerChunkSupplier = framesPerChunkSupplier;
        this.chunkIntervalJitterSupplier = chunkIntervalJitterSupplier;
        this.vadAudioFrames = List.copyOf(vadAudioFrames);
        this.onFinished = onFinished;
    }

    /** Called for each incoming text delta from model. Thread-safe. */
    public synchronized void onTextDelta(String text) {
        if (stopped) return;
        if (firstTextDeltaTs < 0) {
            firstTextDeltaTs = System.currentTimeMillis();
            observability.onTtsStarted(this);
            long delay = firstAudioLatencySupplier.get();
            startFuture = executor.schedule(this::startSending, delay, TimeUnit.MILLISECONDS);
            log.debug("TTS text delta received, audio starts in {}ms sessionId={} responseId={}", delay, sessionId, responseId);
        }
    }

    private int currentCycleChunkCount() {
        int fpc = framesPerChunkSupplier.get();
        return vadAudioFrames.isEmpty() ? 0 : (vadAudioFrames.size() + fpc - 1) / fpc;
    }

    private synchronized void startSending() {
        if (stopped) return;
        if (currentCycleChunkCount() == 0) {
            if (textCompleted) {
                finishNormally();
            }
            return;
        }
        expectedNextChunkTs = System.currentTimeMillis();
        scheduleNextChunk(0);
        log.debug("TTS audio sending started sessionId={} responseId={}", sessionId, responseId);
    }

    private void scheduleNextChunk(long delayMs) {
        sendFuture = executor.schedule(() -> {
            sendChunk();
            if (!stopped) {
                long interval = chunkIntervalSupplier.get();
                long jitter = chunkIntervalJitterSupplier.get();
                long next = interval;
                if (jitter > 0) {
                    next += ThreadLocalRandom.current().nextLong(-jitter, jitter + 1);
                    next = Math.max(1, next);
                }
                scheduleNextChunk(next);
            }
        }, delayMs, TimeUnit.MILLISECONDS);
    }

    private void sendChunk() {
        if (stopped) return;
        long now = System.currentTimeMillis();
        int seq = chunksSent.getAndIncrement();
        int framesPerChunk = framesPerChunkSupplier.get();

        // Delay detection
        if (expectedNextChunkTs > 0) {
            long delayMs = now - expectedNextChunkTs;
            int threshold = chunkDelayThresholdSupplier.get();
            if (delayMs > threshold) {
                hasChunkDelay = true;
                if (delayMs > maxChunkDelayMs) maxChunkDelayMs = (int) delayMs;
                observability.onTtsChunkDelay(this, seq, delayMs, expectedNextChunkTs, now);
                log.warn("TTS chunk delayed seq={} delayMs={} sessionId={}", seq, delayMs, sessionId);
            }
        }
        expectedNextChunkTs = now + chunkIntervalSupplier.get();

        // In-time ratio tracking: a chunk is "in time" if it arrives before
        // the client's audio buffer from previously sent chunks runs dry.
        long audioDurationMs = (long) framesPerChunk * FRAME_DURATION_MS;
        chunksTotal++;
        if (seq == 0) {
            chunksInTime++;
            clientPlayheadMs = now + audioDurationMs;
        } else if (now <= clientPlayheadMs) {
            chunksInTime++;
            clientPlayheadMs += audioDurationMs;
        } else {
            // late: buffer already empty → stutter
            clientPlayheadMs = now + audioDurationMs;
        }

        // First chunk: record timing
        if (seq == 0) {
            firstChunkSentTs = now;
            observability.onTtsFirstChunk(this);
        }

        // Build binary frame with dynamic chunk size
        int pcmSize = framesPerChunk * INPUT_FRAME_SIZE;
        int cycleCount = currentCycleChunkCount();
        int cycleChunkIdx = cycleCount == 0 ? 0 : seq % cycleCount;
        byte[] pcm = buildPcm(cycleChunkIdx, framesPerChunk, pcmSize);
        byte[] frame = new byte[HEADER_SIZE + pcmSize];
        ByteBuffer buf = ByteBuffer.wrap(frame);
        buf.putInt(seq);
        buf.putInt((int)(now & 0x7FFFFFFF));
        buf.put(pcm);

        gateway.pushBinary(sessionId, frame);
        log.debug("TTS chunk sent seq={} sessionId={}", seq, sessionId);

        if (textCompleted && cycleCount > 0 && (seq + 1) % cycleCount == 0) {
            finishNormally();
        }
    }

    private byte[] buildPcm(int cycleChunkIdx, int framesPerChunk, int pcmSize) {
        byte[] result = new byte[pcmSize];
        if (vadAudioFrames.isEmpty()) return result;
        int baseFrameIdx = cycleChunkIdx * framesPerChunk;
        for (int i = 0; i < framesPerChunk; i++) {
            int frameIdx = baseFrameIdx + i;
            if (frameIdx >= vadAudioFrames.size()) break;
            byte[] src = vadAudioFrames.get(frameIdx);
            int copyLen = Math.min(INPUT_FRAME_SIZE, src.length);
            System.arraycopy(src, 0, result, i * INPUT_FRAME_SIZE, copyLen);
        }
        return result;
    }

    /** Marks the text stream as completed. Audio may continue until the current cycle ends. */
    public synchronized void markTextCompleted() {
        if (stopped) return;
        textCompleted = true;
        int cycleCount = currentCycleChunkCount();
        if (cycleCount == 0) {
            if (startFuture == null && sendFuture == null) {
                finishNormally();
            }
            return;
        }
        if (chunksSent.get() > 0 && chunksSent.get() % cycleCount == 0) {
            finishNormally();
        }
    }

    /** Stop TTS output. bargeIn=true means user interrupted, false means response completed. */
    public synchronized void stop(boolean bargeIn) {
        if (stopped) return;
        stopped = true;
        this.bargeIn = bargeIn;
        if (startFuture != null) startFuture.cancel(false);
        if (sendFuture != null) sendFuture.cancel(false);
        observability.onTtsEnded(this, bargeIn);
        onFinished.accept(this);

        log.info("TTS stopped bargeIn={} chunksSent={} sessionId={} responseId={}", bargeIn, chunksSent.get(), sessionId, responseId);
    }

    private synchronized void finishNormally() {
        stop(false);
    }

    // ── Accessors for ObservabilityService ──────────────────────────────────
    public String getSessionId() { return sessionId; }
    public String getResponseId() { return responseId; }
    public String getTurnId() { return turnId; }
    public String getTraceId() { return traceId; }
    public String getAgentId() { return agentId; }
    public long getVadEndTs() { return vadEndTs; }
    public long getFirstTextDeltaTs() { return firstTextDeltaTs; }
    public long getFirstChunkSentTs() { return firstChunkSentTs; }
    public int getChunksSent() { return chunksSent.get(); }
    public boolean isBargeIn() { return bargeIn; }
    public boolean isHasChunkDelay() { return hasChunkDelay; }
    public int getMaxChunkDelayMs() { return maxChunkDelayMs; }
    public boolean isStopped() { return stopped; }
    public boolean isTextCompleted() { return textCompleted; }
    public int getCycleChunkCount() { return currentCycleChunkCount(); }
    public int getChunksTotal() { return chunksTotal; }
    public int getChunksInTime() { return chunksInTime; }
}
