package com.demo.textcall.core.model;

public class ResponseState {
    private final String responseId;
    private final String sessionId;
    private final String turnId;
    private final String agentId;
    private volatile ResponseStatus status;
    private final StringBuilder visibleText = new StringBuilder();
    private final long createdAt;
    private volatile Long firstVisibleTokenAt;
    private volatile Long completedAt;
    private volatile Long canceledAt;
    private volatile int visibleTokenCount;
    private volatile String runId;

    public ResponseState(String responseId, String sessionId, String turnId, String agentId) {
        this.responseId = responseId;
        this.sessionId = sessionId;
        this.turnId = turnId;
        this.agentId = agentId;
        this.status = ResponseStatus.CREATED;
        this.createdAt = System.currentTimeMillis();
    }

    public String getResponseId() { return responseId; }
    public String getSessionId() { return sessionId; }
    public String getTurnId() { return turnId; }
    public String getAgentId() { return agentId; }
    public ResponseStatus getStatus() { return status; }
    public void setStatus(ResponseStatus status) { this.status = status; }
    public String getVisibleText() { return visibleText.toString(); }
    public void appendVisibleText(String text) { visibleText.append(text); }
    public long getCreatedAt() { return createdAt; }
    public Long getFirstVisibleTokenAt() { return firstVisibleTokenAt; }
    public void setFirstVisibleTokenAt(Long ts) { this.firstVisibleTokenAt = ts; }
    public Long getCompletedAt() { return completedAt; }
    public void setCompletedAt(Long ts) { this.completedAt = ts; }
    public Long getCanceledAt() { return canceledAt; }
    public void setCanceledAt(Long ts) { this.canceledAt = ts; }
    public int getVisibleTokenCount() { return visibleTokenCount; }
    public void incrementVisibleTokenCount(int count) { this.visibleTokenCount += count; }
    public String getRunId() { return runId; }
    public void setRunId(String runId) { this.runId = runId; }
}
