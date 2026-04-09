package com.demo.textcall.observability;

import com.demo.textcall.observability.model.Span;
import com.demo.textcall.observability.model.TraceEvent;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Stream;

@Component
public class TraceStore {

    // sessionId -> spans (append-only)
    private final Map<String, CopyOnWriteArrayList<Span>> spansBySession = new ConcurrentHashMap<>();
    // spanId -> Span (for fast lookup during updates)
    private final Map<String, Span> spansById = new ConcurrentHashMap<>();
    // sessionId -> events
    private final Map<String, CopyOnWriteArrayList<TraceEvent>> eventsBySession = new ConcurrentHashMap<>();

    public void upsertSpan(Span span) {
        String sessionId = span.getSessionId();
        if (sessionId == null) return;
        spansById.put(span.getSpanId(), span);
        spansBySession.computeIfAbsent(sessionId, k -> new CopyOnWriteArrayList<>())
                .removeIf(s -> s.getSpanId().equals(span.getSpanId()));
        spansBySession.get(sessionId).add(span);
    }

    public void addEvent(TraceEvent event) {
        String sessionId = event.getSessionId();
        if (sessionId == null) return;
        eventsBySession.computeIfAbsent(sessionId, k -> new CopyOnWriteArrayList<>()).add(event);
    }

    public Span getSpan(String spanId) {
        return spansById.get(spanId);
    }

    public List<Span> getSpansBySession(String sessionId) {
        var list = spansBySession.get(sessionId);
        return list != null ? List.copyOf(list) : List.of();
    }

    public List<TraceEvent> getEventsBySession(String sessionId) {
        var list = eventsBySession.get(sessionId);
        return list != null ? List.copyOf(list) : List.of();
    }

    /** Filter spans across all sessions by optional dimensions. */
    public List<Span> querySpans(String sessionId, String agentId, String modelName, String toolName) {
        Stream<Span> stream;
        if (sessionId != null) {
            stream = getSpansBySession(sessionId).stream();
        } else {
            stream = spansBySession.values().stream().flatMap(List::stream);
        }
        if (agentId != null) {
            stream = stream.filter(s -> agentId.equals(s.getAttributes().get("agentId")));
        }
        if (modelName != null) {
            stream = stream.filter(s -> modelName.equals(s.getAttributes().get("modelName")));
        }
        if (toolName != null) {
            stream = stream.filter(s -> toolName.equals(s.getAttributes().get("toolName")));
        }
        return stream.toList();
    }

    public List<String> getAllSessionIds() {
        return List.copyOf(spansBySession.keySet());
    }
}
