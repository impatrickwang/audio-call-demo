package com.demo.textcall.core;

import com.demo.textcall.observability.MetricsStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Tracks audio chunk arrival timing for a session.
 * Metrics only — no trace integration.
 *
 * Expected arrival: base_ts + seqNum * 20ms
 * Actual arrival:   serverArrivalTs
 * Delay:            actual - expected  (positive = late)
 *
 * Additionally samples audio_upload_realtime_ratio every SAMPLE_INTERVAL_MS:
 *   ratio = (chunksInWindow * 20ms) / wallClockElapsed
 *   1.0 = perfect real-time, < 1.0 = slower than real-time (stutter risk)
 */
public class AudioDeliveryTracker {

    private static final Logger log = LoggerFactory.getLogger(AudioDeliveryTracker.class);
    private static final long CHUNK_INTERVAL_MS = 20;
    private static final long SAMPLE_INTERVAL_MS = 1000;

    private final String sessionId;
    private final String agentId;
    private final MetricsStore metricsStore;
    private final ScheduledExecutorService executor;

    // Per-chunk delay tracking (flushed per VAD cycle)
    private volatile long baseTs = -1;
    private final List<Double> delays = Collections.synchronizedList(new ArrayList<>());

    // Periodic realtime ratio sampling
    private volatile ScheduledFuture<?> sampleFuture;
    private long windowStartTs = -1;
    private int chunksInWindow = 0;

    public AudioDeliveryTracker(String sessionId, String agentId, MetricsStore metricsStore,
                                ScheduledExecutorService executor) {
        this.sessionId = sessionId;
        this.agentId = agentId;
        this.metricsStore = metricsStore;
        this.executor = executor;
    }

    public void onFrame(int seqNum, long serverArrivalTs) {
        if (baseTs < 0) {
            baseTs = serverArrivalTs; // calibrate on first frame
        }
        long expectedTs = baseTs + (long) seqNum * CHUNK_INTERVAL_MS;
        double delay = serverArrivalTs - expectedTs;
        delays.add(delay);

        // Realtime ratio sampling: start periodic timer on first chunk
        synchronized (this) {
            chunksInWindow++;
            if (windowStartTs < 0) {
                windowStartTs = serverArrivalTs;
                if (sampleFuture == null) {
                    sampleFuture = executor.scheduleAtFixedRate(
                            this::sampleRealtimeRatio,
                            SAMPLE_INTERVAL_MS, SAMPLE_INTERVAL_MS, TimeUnit.MILLISECONDS);
                }
            }
        }
    }

    private void sampleRealtimeRatio() {
        long now = System.currentTimeMillis();
        int chunks;
        long startTs;
        synchronized (this) {
            chunks = chunksInWindow;
            startTs = windowStartTs;
            chunksInWindow = 0;
            windowStartTs = now;
        }
        if (chunks == 0 || startTs < 0) return;
        long receiveDurationMs = now - startTs;
        if (receiveDurationMs <= 0) return;
        double audioDurationMs = chunks * CHUNK_INTERVAL_MS;
        double ratio = audioDurationMs / receiveDurationMs;
        metricsStore.record("audio_upload_realtime_ratio", ratio,
                Map.of("sessionId", sessionId, "agentId", agentId));
        log.debug("Audio realtime ratio sessionId={} chunks={} ratio={:.3f}", sessionId, chunks, ratio);
    }

    /** Stop periodic sampling and flush the final partial window. */
    public void stop() {
        if (sampleFuture != null) {
            sampleFuture.cancel(false);
            sampleFuture = null;
        }
        sampleRealtimeRatio();
    }

    /** Compute P50/P95 over accumulated delay samples and write to MetricsStore, then clear. */
    public void flushMetrics() {
        List<Double> snapshot;
        synchronized (delays) {
            if (delays.isEmpty()) return;
            snapshot = new ArrayList<>(delays);
            delays.clear();
        }
        baseTs = -1; // reset base for next audio stream

        double p50 = percentile(snapshot, 50);
        double p95 = percentile(snapshot, 95);
        log.debug("Audio delivery sessionId={} samples={} p50={:.1f}ms p95={:.1f}ms",
                sessionId, snapshot.size(), p50, p95);

        metricsStore.record("audio_chunk_delay_ms", p50,
                Map.of("sessionId", sessionId, "percentile", "p50"));
        metricsStore.record("audio_chunk_delay_ms", p95,
                Map.of("sessionId", sessionId, "percentile", "p95"));
    }

    private double percentile(List<Double> values, int p) {
        if (values.isEmpty()) return 0;
        List<Double> sorted = new ArrayList<>(values);
        Collections.sort(sorted);
        int idx = (int) Math.ceil(p / 100.0 * sorted.size()) - 1;
        return sorted.get(Math.max(0, idx));
    }
}
