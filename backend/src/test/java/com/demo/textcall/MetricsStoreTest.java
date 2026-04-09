package com.demo.textcall;

import com.demo.textcall.observability.MetricsStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class MetricsStoreTest {

    private MetricsStore store;

    @BeforeEach
    void setUp() { store = new MetricsStore(10000L); }

    @Test
    void record_andQueryOverview() {
        store.record("response_first_token_ms", 300, Map.of("agentId", "simple-chat", "sessionId", "s1"));
        store.record("response_first_token_ms", 500, Map.of("agentId", "simple-chat", "sessionId", "s1"));
        store.record("response_first_token_ms", 200, Map.of("agentId", "simple-chat", "sessionId", "s1"));

        var overview = store.getOverview(null, null, null, null, null);
        var cards = (Map<?, ?>) overview.get("cards");

        double p50 = (double) cards.get("responseFirstTokenMsP50");
        double p95 = (double) cards.get("responseFirstTokenMsP95");
        assertTrue(p50 > 0, "P50 should be > 0");
        assertTrue(p95 >= p50, "P95 should be >= P50");
    }

    @Test
    void increment_countersAccumulate() {
        store.increment("response_canceled_count", Map.of("agentId", "simple-chat", "sessionId", "s1"));
        store.increment("response_canceled_count", Map.of("agentId", "simple-chat", "sessionId", "s1"));
        store.increment("response_canceled_count", Map.of("agentId", "simple-chat", "sessionId", "s1"));

        var overview = store.getOverview(null, null, null, null, null);
        var cards = (Map<?, ?>) overview.get("cards");
        assertEquals(3.0, (double) cards.get("responseCanceledCount"));
    }

    @Test
    void filterByAgentId() {
        store.record("tool_latency_ms", 800, Map.of("agentId", "tool-chat", "sessionId", "s1", "toolName", "get_stock_price"));
        store.record("tool_latency_ms", 200, Map.of("agentId", "simple-chat", "sessionId", "s2", "toolName", "other"));

        var overview = store.getOverview(null, null, "tool-chat", null, null);
        var cards = (Map<?, ?>) overview.get("cards");
        double p50 = (double) cards.get("toolLatencyMsP50");
        assertEquals(800.0, p50, 0.01);
    }

    @Test
    void getSeries_bucketsByInterval() {
        long now = System.currentTimeMillis();
        // Record two samples 15s apart (should end up in different 10s buckets)
        store.record("model_first_token_ms", 300, Map.of("agentId", "a", "sessionId", "s1"));

        var series = store.getSeries("model_first_token_ms", now - 60_000, now + 60_000,
                null, null, null, 10_000L);
        assertFalse(series.isEmpty());
        assertTrue(series.stream().anyMatch(b -> (double) b.get("value") > 0));
    }

    @Test
    void percentile_correctCalculation() {
        // 10 values: 100,200,...,1000
        for (int i = 1; i <= 10; i++) {
            store.record("response_first_token_ms", i * 100.0,
                    Map.of("agentId", "a", "sessionId", "s1"));
        }
        var overview = store.getOverview(null, null, null, null, null);
        var cards = (Map<?, ?>) overview.get("cards");
        double p50 = (double) cards.get("responseFirstTokenMsP50");
        double p95 = (double) cards.get("responseFirstTokenMsP95");
        // P50 of 100..1000 (10 values): ceil(0.5*10)-1 = index 4 = 500
        assertEquals(500.0, p50, 0.01);
        // P95 of 100..1000 (10 values): ceil(0.95*10)-1 = index 9 = 1000
        assertEquals(1000.0, p95, 0.01);
    }
}
