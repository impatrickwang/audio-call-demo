package com.demo.textcall.core.model;

public class RequestState {
    private final String requestId;   // "req-{turnId}"
    private final String sessionId;
    private final String turnId;
    private final String traceId;
    private volatile RequestStatus status;
    private volatile long vadStartTs;
    private volatile long firstPartialTs = -1;
    private volatile long vadEndTs = -1;
    private volatile long asrFinalTs = -1;
    private volatile int partialCount = 0;
    private volatile String transcript = "";

    public enum RequestStatus { RUNNING, COMPLETED }

    public RequestState(String sessionId, String turnId, long vadStartTs) {
        this.requestId = "req-" + turnId;
        this.sessionId = sessionId;
        this.turnId = turnId;
        this.traceId = "trace-" + turnId;
        this.status = RequestStatus.RUNNING;
        this.vadStartTs = vadStartTs;
    }

    public String getRequestId() { return requestId; }
    public String getSessionId() { return sessionId; }
    public String getTurnId() { return turnId; }
    public String getTraceId() { return traceId; }
    public RequestStatus getStatus() { return status; }
    public void setStatus(RequestStatus status) { this.status = status; }
    public long getVadStartTs() { return vadStartTs; }
    public long getFirstPartialTs() { return firstPartialTs; }
    public void setFirstPartialTs(long ts) { this.firstPartialTs = ts; }
    public long getVadEndTs() { return vadEndTs; }
    public void setVadEndTs(long ts) { this.vadEndTs = ts; }
    public long getAsrFinalTs() { return asrFinalTs; }
    public void setAsrFinalTs(long ts) { this.asrFinalTs = ts; }
    public int getPartialCount() { return partialCount; }
    public void incrementPartialCount() { this.partialCount++; }
    public String getTranscript() { return transcript; }
    public void setTranscript(String transcript) { this.transcript = transcript; }
}
