package com.demo.textcall.controller;

import com.demo.textcall.observability.TraceStore;
import com.demo.textcall.observability.model.Span;
import com.demo.textcall.observability.model.TraceEvent;
import com.demo.textcall.store.SessionRuntimeStore;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.*;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/traces")
public class TraceController {

    private final TraceStore traceStore;
    private final SessionRuntimeStore sessionRuntimeStore;

    public TraceController(TraceStore traceStore, SessionRuntimeStore sessionRuntimeStore) {
        this.traceStore = traceStore;
        this.sessionRuntimeStore = sessionRuntimeStore;
    }

    /** Single session trace: all spans and events. */
    @GetMapping("/sessions/{sessionId}")
    public ResponseEntity<Map<String, Object>> getSessionTrace(@PathVariable String sessionId) {
        var session = sessionRuntimeStore.get(sessionId);
        if (session == null) return ResponseEntity.notFound().build();

        List<Span> spans = traceStore.getSpansBySession(sessionId);
        List<TraceEvent> events = traceStore.getEventsBySession(sessionId);

        return ResponseEntity.ok(Map.of(
                "session", Map.of(
                        "sessionId", session.getSessionId(),
                        "agentId", session.getAgentId(),
                        "status", session.getStatus().name(),
                        "startTs", session.getCreatedAt()
                ),
                "spans", spans.stream().map(this::spanToMap).toList(),
                "events", events.stream().map(this::eventToMap).toList()
        ));
    }

    /**
     * Trace list: turn-level summaries, filterable by sessionId / agentId / modelName / toolName.
     */
    @GetMapping
    public ResponseEntity<Map<String, Object>> listTraces(
            @RequestParam(required = false) String sessionId,
            @RequestParam(required = false) String agentId,
            @RequestParam(required = false) String modelName,
            @RequestParam(required = false) String toolName) {

        List<Span> matchingSpans = traceStore.querySpans(sessionId, agentId, modelName, toolName);

        // Group by traceId and return one entry per trace (turn)
        Map<String, List<Span>> byTrace = matchingSpans.stream()
                .collect(Collectors.groupingBy(Span::getTraceId));

        List<Map<String, Object>> items = byTrace.entrySet().stream()
                .map(e -> traceToSummary(e.getKey(), e.getValue()))
                .sorted(Comparator.comparingLong(m -> (Long) m.get("startTs")))
                .toList();

        Map<String, Object> result = new HashMap<>();
        result.put("items", items);
        result.put("nextCursor", null);
        return ResponseEntity.ok(result);
    }

    private Map<String, Object> traceToSummary(String traceId, List<Span> spans) {
        Span root = spans.stream()
                .filter(s -> s.getParentSpanId() == null || s.getName().equals("turn"))
                .findFirst()
                .orElse(spans.get(0));
        String agentId = spans.stream()
                .map(s -> s.getAttributes().get("agentId"))
                .filter(Objects::nonNull)
                .findFirst().orElse("");
        var m = new HashMap<String, Object>();
        m.put("traceId", traceId);
        m.put("sessionId", root.getAttributes().getOrDefault("sessionId", ""));
        m.put("agentId", agentId);
        m.put("status", root.getStatus().name());
        m.put("startTs", root.getStartTs());
        m.put("endTs", root.getEndTs());
        return m;
    }

    private Map<String, Object> spanToMap(Span s) {
        var m = new HashMap<String, Object>();
        m.put("spanId", s.getSpanId());
        m.put("parentSpanId", s.getParentSpanId());
        m.put("traceId", s.getTraceId());
        m.put("name", s.getName());
        m.put("status", s.getStatus().name());
        m.put("attributes", s.getAttributes());
        m.put("startTs", s.getStartTs());
        m.put("endTs", s.getEndTs());
        return m;
    }

    private Map<String, Object> eventToMap(TraceEvent e) {
        var m = new HashMap<String, Object>();
        m.put("eventId", e.getEventId());
        m.put("traceId", e.getTraceId());
        m.put("spanId", e.getSpanId());
        m.put("name", e.getName());
        m.put("attributes", e.getAttributes());
        m.put("ts", e.getTs());
        return m;
    }
}
