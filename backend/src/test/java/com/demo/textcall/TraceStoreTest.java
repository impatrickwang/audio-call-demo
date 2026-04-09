package com.demo.textcall;

import com.demo.textcall.observability.TraceStore;
import com.demo.textcall.observability.model.Span;
import com.demo.textcall.observability.model.SpanStatus;
import com.demo.textcall.observability.model.TraceEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class TraceStoreTest {

    private TraceStore store;

    @BeforeEach
    void setUp() { store = new TraceStore(); }

    private Span span(String spanId, String sessionId, String agentId, String modelName, String toolName) {
        var attrs = new java.util.HashMap<String, String>();
        attrs.put("sessionId", sessionId);
        if (agentId != null) attrs.put("agentId", agentId);
        if (modelName != null) attrs.put("modelName", modelName);
        if (toolName != null) attrs.put("toolName", toolName);
        return new Span(spanId, null, "trace-1", "test", attrs, System.currentTimeMillis());
    }

    @Test
    void upsertAndRetrieve() {
        var s = span("sp-1", "sess-1", "agent-a", null, null);
        store.upsertSpan(s);

        var spans = store.getSpansBySession("sess-1");
        assertEquals(1, spans.size());
        assertEquals("sp-1", spans.get(0).getSpanId());
    }

    @Test
    void upsert_updatesExistingSpan() {
        var s = span("sp-1", "sess-1", "agent-a", null, null);
        store.upsertSpan(s);
        s.setStatus(SpanStatus.COMPLETED);
        s.setEndTs(System.currentTimeMillis());
        store.upsertSpan(s);

        var spans = store.getSpansBySession("sess-1");
        assertEquals(1, spans.size());
        assertEquals(SpanStatus.COMPLETED, spans.get(0).getStatus());
        assertNotNull(spans.get(0).getEndTs());
    }

    @Test
    void filterByAgentId() {
        store.upsertSpan(span("sp-1", "sess-1", "agent-a", null, null));
        store.upsertSpan(span("sp-2", "sess-1", "agent-b", null, null));

        var result = store.querySpans(null, "agent-a", null, null);
        assertEquals(1, result.size());
        assertEquals("sp-1", result.get(0).getSpanId());
    }

    @Test
    void filterByModelName() {
        store.upsertSpan(span("sp-1", "sess-1", null, "mock-gpt", null));
        store.upsertSpan(span("sp-2", "sess-1", null, "mock-other", null));

        var result = store.querySpans(null, null, "mock-gpt", null);
        assertEquals(1, result.size());
    }

    @Test
    void filterByToolName() {
        store.upsertSpan(span("sp-1", "sess-1", null, null, "get_stock_price"));
        store.upsertSpan(span("sp-2", "sess-2", null, null, "other_tool"));

        var result = store.querySpans(null, null, null, "get_stock_price");
        assertEquals(1, result.size());
    }

    @Test
    void filterBySessionId() {
        store.upsertSpan(span("sp-1", "sess-1", "agent-a", null, null));
        store.upsertSpan(span("sp-2", "sess-2", "agent-a", null, null));

        var result = store.querySpans("sess-1", null, null, null);
        assertEquals(1, result.size());
        assertEquals("sp-1", result.get(0).getSpanId());
    }

    @Test
    void addEvent_retrievedBySession() {
        var event = new TraceEvent("evt-1", "trace-1", "sp-1", "model.first_token",
                Map.of("sessionId", "sess-1"), System.currentTimeMillis());
        store.addEvent(event);

        var events = store.getEventsBySession("sess-1");
        assertEquals(1, events.size());
        assertEquals("model.first_token", events.get(0).getName());
    }
}
