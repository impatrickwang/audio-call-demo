package com.demo.textcall.core;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.function.Supplier;

/**
 * Simulates ASR/VAD processing for a single session.
 *
 * <p>Partials are driven by received audio chunks: every CHUNKS_PER_PARTIAL (10 = 200ms)
 * chunks after vad_start, one "测试" partial is emitted — but only after
 * faultConfig.asrStreamingLagMs has elapsed from vad_start.
 *
 * <p>asr.final is scheduled faultConfig.asrLatencyMs after vad_end.
 */
public class AsrProcessor {

    private static final Logger log = LoggerFactory.getLogger(AsrProcessor.class);
    private static final int CHUNKS_PER_PARTIAL = 10; // 200ms / 20ms per chunk

    private final String sessionId;
    private final ScheduledExecutorService executor;
    private final Supplier<Long> asrStreamingLagSupplier;
    private final Supplier<Long> asrLatencySupplier;
    private final BiConsumer<String, String> onPartial;   // (sessionId, text)
    private final BiConsumer<String, String> onFinal;     // (sessionId, transcript)

    private volatile boolean vadActive = false;
    private volatile long vadStartTs = -1;
    private volatile int chunksAfterVadStart = 0;
    private volatile int partialEmitCount = 0;
    private volatile ScheduledFuture<?> asrFinalFuture;

    public AsrProcessor(String sessionId,
                        ScheduledExecutorService executor,
                        Supplier<Long> asrStreamingLagSupplier,
                        Supplier<Long> asrLatencySupplier,
                        BiConsumer<String, String> onPartial,
                        BiConsumer<String, String> onFinal) {
        this.sessionId = sessionId;
        this.executor = executor;
        this.asrStreamingLagSupplier = asrStreamingLagSupplier;
        this.asrLatencySupplier = asrLatencySupplier;
        this.onPartial = onPartial;
        this.onFinal = onFinal;
    }

    /** Called when frontend sends audio.vad_start. */
    public void onVadStart(long vadStartTs) {
        this.vadActive = true;
        this.vadStartTs = vadStartTs;
        this.chunksAfterVadStart = 0;
        this.partialEmitCount = 0;
        // Cancel any pending asr.final from a previous VAD cycle
        if (asrFinalFuture != null) asrFinalFuture.cancel(false);
        log.debug("ASR VAD start sessionId={}", sessionId);
    }

    /** Called for every received binary audio frame. Must be fast (no lock). */
    public void onAudioChunk() {
        if (!vadActive) return;
        int count = ++chunksAfterVadStart;
        long now = System.currentTimeMillis();
        long lagMs = asrStreamingLagSupplier.get();

        if (count % CHUNKS_PER_PARTIAL == 0 && (now - vadStartTs) >= lagMs) {
            partialEmitCount++;
            onPartial.accept(sessionId, "测试");
        }
    }

    /** Called when frontend sends audio.vad_end. Schedules asr.final. */
    public void onVadEnd(long vadEndTs) {
        vadActive = false;
        long latencyMs = asrLatencySupplier.get();
        log.debug("ASR VAD end sessionId={} partials={} asrLatency={}ms", sessionId, partialEmitCount, latencyMs);

        asrFinalFuture = executor.schedule(() -> {
            String transcript = "测试".repeat(Math.max(1, partialEmitCount));
            onFinal.accept(sessionId, transcript);
        }, latencyMs, TimeUnit.MILLISECONDS);
    }

    public boolean isVadActive() { return vadActive; }

    /** Reset for reuse (e.g. new session or re-init). */
    public void reset() {
        vadActive = false;
        vadStartTs = -1;
        chunksAfterVadStart = 0;
        partialEmitCount = 0;
        if (asrFinalFuture != null) asrFinalFuture.cancel(false);
        asrFinalFuture = null;
    }
}
