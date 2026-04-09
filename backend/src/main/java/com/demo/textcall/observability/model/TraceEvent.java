package com.demo.textcall.observability.model;

import java.util.Map;

public class TraceEvent {
    private final String eventId;
    private final String traceId;
    private final String spanId;
    private final String name;
    private final Map<String, String> attributes;
    private final long ts;

    public TraceEvent(String eventId, String traceId, String spanId,
                      String name, Map<String, String> attributes, long ts) {
        this.eventId = eventId;
        this.traceId = traceId;
        this.spanId = spanId;
        this.name = name;
        this.attributes = attributes;
        this.ts = ts;
    }

    public String getEventId() { return eventId; }
    public String getTraceId() { return traceId; }
    public String getSpanId() { return spanId; }
    public String getName() { return name; }
    public Map<String, String> getAttributes() { return attributes; }
    public long getTs() { return ts; }

    public String getSessionId() { return attributes.get("sessionId"); }
}
