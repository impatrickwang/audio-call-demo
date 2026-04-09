package com.demo.textcall.core.model;

public class AgentEvent {
    private final String type;
    private final String sessionId;
    private final String turnId;
    private final String responseId;
    private final String agentId;
    private final String runId;
    private final String modelCallId;
    private final String modelName;
    private final String toolCallId;
    private final String toolName;
    private final String textDelta;
    private final Integer tokenCount;
    private final Integer outputTokenCount;
    private final String toolResult;
    private final long ts;

    private AgentEvent(Builder b) {
        this.type = b.type;
        this.sessionId = b.sessionId;
        this.turnId = b.turnId;
        this.responseId = b.responseId;
        this.agentId = b.agentId;
        this.runId = b.runId;
        this.modelCallId = b.modelCallId;
        this.modelName = b.modelName;
        this.toolCallId = b.toolCallId;
        this.toolName = b.toolName;
        this.textDelta = b.textDelta;
        this.tokenCount = b.tokenCount;
        this.outputTokenCount = b.outputTokenCount;
        this.toolResult = b.toolResult;
        this.ts = b.ts;
    }

    public String getType() { return type; }
    public String getSessionId() { return sessionId; }
    public String getTurnId() { return turnId; }
    public String getResponseId() { return responseId; }
    public String getAgentId() { return agentId; }
    public String getRunId() { return runId; }
    public String getModelCallId() { return modelCallId; }
    public String getModelName() { return modelName; }
    public String getToolCallId() { return toolCallId; }
    public String getToolName() { return toolName; }
    public String getTextDelta() { return textDelta; }
    public Integer getTokenCount() { return tokenCount; }
    public Integer getOutputTokenCount() { return outputTokenCount; }
    public String getToolResult() { return toolResult; }
    public long getTs() { return ts; }

    public static Builder builder(String type, String sessionId, String turnId,
                                  String responseId, String agentId, String runId) {
        return new Builder(type, sessionId, turnId, responseId, agentId, runId);
    }

    public static class Builder {
        private final String type;
        private final String sessionId;
        private final String turnId;
        private final String responseId;
        private final String agentId;
        private final String runId;
        private String modelCallId;
        private String modelName;
        private String toolCallId;
        private String toolName;
        private String textDelta;
        private Integer tokenCount;
        private Integer outputTokenCount;
        private String toolResult;
        private long ts = System.currentTimeMillis();

        private Builder(String type, String sessionId, String turnId,
                        String responseId, String agentId, String runId) {
            this.type = type;
            this.sessionId = sessionId;
            this.turnId = turnId;
            this.responseId = responseId;
            this.agentId = agentId;
            this.runId = runId;
        }

        public Builder modelCallId(String v) { this.modelCallId = v; return this; }
        public Builder modelName(String v) { this.modelName = v; return this; }
        public Builder toolCallId(String v) { this.toolCallId = v; return this; }
        public Builder toolName(String v) { this.toolName = v; return this; }
        public Builder textDelta(String v) { this.textDelta = v; return this; }
        public Builder tokenCount(int v) { this.tokenCount = v; return this; }
        public Builder outputTokenCount(int v) { this.outputTokenCount = v; return this; }
        public Builder toolResult(String v) { this.toolResult = v; return this; }
        public Builder ts(long v) { this.ts = v; return this; }
        public AgentEvent build() { return new AgentEvent(this); }
    }
}
