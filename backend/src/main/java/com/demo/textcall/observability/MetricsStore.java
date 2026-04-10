package com.demo.textcall.observability;

import com.demo.textcall.observability.model.MetricSample;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;

@Component
public class MetricsStore {

    private final long bucketIntervalMs;
    private final Map<String, CopyOnWriteArrayList<MetricSample>> samples = new ConcurrentHashMap<>();
    private final Map<String, AtomicLong> counters = new ConcurrentHashMap<>();

    public MetricsStore(
            @Value("${textcall.metrics-bucket-interval-ms:10000}") long bucketIntervalMs) {
        this.bucketIntervalMs = bucketIntervalMs;
    }

    // ── Write ────────────────────────────────────────────────────────────────

    public void record(String name, double value, Map<String, String> dims) {
        samples.computeIfAbsent(name, k -> new CopyOnWriteArrayList<>())
                .add(new MetricSample(name, value, dims, System.currentTimeMillis()));
    }

    public void increment(String name, Map<String, String> dims) {
        String key = name + dimensionKey(dims);
        counters.computeIfAbsent(key, k -> new AtomicLong(0)).incrementAndGet();
        // Also record as a sample so it participates in time series
        samples.computeIfAbsent(name, k -> new CopyOnWriteArrayList<>())
                .add(new MetricSample(name, 1.0, dims, System.currentTimeMillis()));
    }

    // ── Read ─────────────────────────────────────────────────────────────────

    /** Overview: latency percentiles, rate averages, counter totals. */
    public Map<String, Object> getOverview(Long from, Long to, String agentId, String modelName, String toolName) {
        long now = System.currentTimeMillis();
        long f = from != null ? from : 0;
        long t = to != null ? to : now;

        Map<String, Object> cards = new LinkedHashMap<>();
        cards.put("responseFirstTokenMsP50", percentile(filteredValues("response_first_token_ms", f, t, agentId, modelName, toolName), 50));
        cards.put("responseFirstTokenMsP95", percentile(filteredValues("response_first_token_ms", f, t, agentId, modelName, toolName), 95));
        cards.put("e2eFirstAudioMsP50", percentile(filteredValues("e2e_first_audio_ms", f, t, agentId, modelName, toolName), 50));
        cards.put("e2eFirstAudioMsP95", percentile(filteredValues("e2e_first_audio_ms", f, t, agentId, modelName, toolName), 95));
        cards.put("modelFirstTokenMsP50", percentile(filteredValues("model_first_token_ms", f, t, agentId, modelName, toolName), 50));
        cards.put("modelFirstTokenMsP95", percentile(filteredValues("model_first_token_ms", f, t, agentId, modelName, toolName), 95));
        cards.put("toolLatencyMsP50", percentile(filteredValues("tool_latency_ms", f, t, agentId, modelName, toolName), 50));
        cards.put("toolLatencyMsP95", percentile(filteredValues("tool_latency_ms", f, t, agentId, modelName, toolName), 95));
        cards.put("ttsInTimeRatioAvg", average(filteredValues("tts_in_time_ratio", f, t, agentId, modelName, toolName)));
        cards.put("audioUploadRealtimeRatioAvg", average(filteredValues("audio_upload_realtime_ratio", f, t, agentId, modelName, toolName)));
        cards.put("modelTokenRateAvg", average(filteredValues("model_token_rate", f, t, agentId, modelName, toolName)));
        cards.put("responseTimeoutCount", sum(filteredValues("response_timeout_count", f, t, agentId, modelName, toolName)));
        cards.put("lateEventDroppedCount", sum(filteredValues("late_event_dropped_count", f, t, agentId, modelName, toolName)));
        cards.put("asrLatencyMsP50", percentile(filteredValues("asr_latency_ms", f, t, agentId, modelName, toolName), 50));
        cards.put("asrLatencyMsP95", percentile(filteredValues("asr_latency_ms", f, t, agentId, modelName, toolName), 95));
        cards.put("asrStreamingLagMsP50", percentile(filteredValues("asr_streaming_lag_ms", f, t, agentId, modelName, toolName), 50));
        cards.put("asrStreamingLagMsP95", percentile(filteredValues("asr_streaming_lag_ms", f, t, agentId, modelName, toolName), 95));
        cards.put("ttsFirstAudioLatencyMsP50", percentile(filteredValues("tts_first_audio_latency_ms", f, t, agentId, modelName, toolName), 50));
        cards.put("ttsFirstAudioLatencyMsP95", percentile(filteredValues("tts_first_audio_latency_ms", f, t, agentId, modelName, toolName), 95));
        cards.put("ttsDurationMsP50", percentile(filteredValues("tts_duration_ms", f, t, agentId, modelName, toolName), 50));
        cards.put("ttsDurationMsP95", percentile(filteredValues("tts_duration_ms", f, t, agentId, modelName, toolName), 95));
        cards.put("ttsChunkDelayMsP95", percentile(filteredValues("tts_chunk_delay_ms", f, t, agentId, modelName, toolName), 95));
        cards.put("bargeInCount", sum(filteredValues("barge_in_count", f, t, agentId, modelName, toolName)));
        cards.put("responseCanceledCount", sum(filteredValues("response_canceled_count", f, t, agentId, modelName, toolName)));

        return Map.of(
                "window", Map.of("from", f, "to", t),
                "filters", Map.of(
                        "agentId", agentId != null ? agentId : "",
                        "modelName", modelName != null ? modelName : "",
                        "toolName", toolName != null ? toolName : ""
                ),
                "cards", cards
        );
    }

    /** Time series: buckets of intervalMs width, each bucket contains average of values. */
    public List<Map<String, Object>> getSeries(String name, Long from, Long to,
                                                String agentId, String modelName, String toolName,
                                                long intervalMs) {
        long now = System.currentTimeMillis();
        long f = from != null ? from : now - 3_600_000; // default 1h
        long t = to != null ? to : now;
        long iv = intervalMs > 0 ? intervalMs : bucketIntervalMs;

        var list = samples.getOrDefault(name, new CopyOnWriteArrayList<>());
        Map<Long, List<Double>> buckets = new TreeMap<>();
        for (var s : list) {
            if (s.ts() < f || s.ts() > t) continue;
            if (!matchesDims(s.dims(), agentId, modelName, toolName)) continue;
            long bucket = (s.ts() / iv) * iv;
            buckets.computeIfAbsent(bucket, k -> new ArrayList<>()).add(s.value());
        }

        List<Map<String, Object>> result = new ArrayList<>();
        for (var entry : buckets.entrySet()) {
            List<Double> vals = entry.getValue();
            double avg = vals.stream().mapToDouble(d -> d).average().orElse(0);
            Map<String, Object> point = new HashMap<>();
            point.put("ts", entry.getKey());
            point.put("value", avg);
            point.put("p50", percentile(vals, 50));
            point.put("p95", percentile(vals, 95));
            result.add(point);
        }
        return result;
    }

    public List<String> getMetricNames() {
        return List.copyOf(samples.keySet());
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private List<Double> filteredValues(String name, long from, long to,
                                        String agentId, String modelName, String toolName) {
        var list = samples.getOrDefault(name, new CopyOnWriteArrayList<>());
        return list.stream()
                .filter(s -> s.ts() >= from && s.ts() <= to)
                .filter(s -> matchesDims(s.dims(), agentId, modelName, toolName))
                .map(MetricSample::value)
                .toList();
    }

    private boolean matchesDims(Map<String, String> dims, String agentId, String modelName, String toolName) {
        if (agentId != null && !agentId.equals(dims.get("agentId"))) return false;
        if (modelName != null && !modelName.equals(dims.get("modelName"))) return false;
        if (toolName != null && !toolName.equals(dims.get("toolName"))) return false;
        return true;
    }

    private double percentile(List<Double> values, int p) {
        if (values.isEmpty()) return 0;
        var sorted = values.stream().sorted().toList();
        int idx = (int) Math.ceil(p / 100.0 * sorted.size()) - 1;
        return sorted.get(Math.max(0, idx));
    }

    private double average(List<Double> values) {
        return values.isEmpty() ? 0 : values.stream().mapToDouble(d -> d).average().orElse(0);
    }

    private double sum(List<Double> values) {
        return values.stream().mapToDouble(d -> d).sum();
    }

    private String dimensionKey(Map<String, String> dims) {
        if (dims == null) return "";
        return dims.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .map(e -> e.getKey() + "=" + e.getValue())
                .reduce("", (a, b) -> a + "," + b);
    }
}
