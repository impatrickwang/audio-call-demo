package com.demo.textcall.core.model;

public class TurnState {
    private final String turnId;
    private final String sessionId;
    private volatile String userText;
    private final long createdAt;
    private String responseId;

    public TurnState(String turnId, String sessionId, String userText) {
        this.turnId = turnId;
        this.sessionId = sessionId;
        this.userText = userText;
        this.createdAt = System.currentTimeMillis();
    }

    public String getTurnId() { return turnId; }
    public String getSessionId() { return sessionId; }
    public String getUserText() { return userText; }
    public void setUserText(String userText) { this.userText = userText; }
    public long getCreatedAt() { return createdAt; }
    public String getResponseId() { return responseId; }
    public void setResponseId(String responseId) { this.responseId = responseId; }
}
