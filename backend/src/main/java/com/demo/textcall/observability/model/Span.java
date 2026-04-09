package com.demo.textcall.observability.model;

import java.util.HashMap;
import java.util.Map;

public class Span {
    private final String spanId;
    private final String parentSpanId;
    private final String traceId;
    private final String name;
    private volatile SpanStatus status;
    private final Map<String, String> attributes;
    private final long startTs;
    private volatile Long endTs;

    public Span(String spanId, String parentSpanId, String traceId,
                String name, Map<String, String> attributes, long startTs) {
        this.spanId = spanId;
        this.parentSpanId = parentSpanId;
        this.traceId = traceId;
        this.name = name;
        this.status = SpanStatus.RUNNING;
        this.attributes = new HashMap<>(attributes);
        this.startTs = startTs;
    }

    public String getSpanId() { return spanId; }
    public String getParentSpanId() { return parentSpanId; }
    public String getTraceId() { return traceId; }
    public String getName() { return name; }
    public SpanStatus getStatus() { return status; }
    public void setStatus(SpanStatus status) { this.status = status; }
    public Map<String, String> getAttributes() { return attributes; }
    public long getStartTs() { return startTs; }
    public Long getEndTs() { return endTs; }
    public void setEndTs(Long endTs) { this.endTs = endTs; }

    public String getSessionId() { return attributes.get("sessionId"); }
}
