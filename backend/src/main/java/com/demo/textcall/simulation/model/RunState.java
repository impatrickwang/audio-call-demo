package com.demo.textcall.simulation.model;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

public class RunState {
    private final String runId;
    private final String sessionId;
    private final String turnId;
    private final String responseId;
    private final String agentId;
    private volatile RunStatus status;
    private final List<Future<?>> scheduledTasks = new CopyOnWriteArrayList<>();
    private final AtomicInteger modelCallSeq = new AtomicInteger(0);
    private final AtomicInteger toolCallSeq = new AtomicInteger(0);

    public RunState(String runId, String sessionId, String turnId,
                    String responseId, String agentId) {
        this.runId = runId;
        this.sessionId = sessionId;
        this.turnId = turnId;
        this.responseId = responseId;
        this.agentId = agentId;
        this.status = RunStatus.CREATED;
    }

    public String getRunId() { return runId; }
    public String getSessionId() { return sessionId; }
    public String getTurnId() { return turnId; }
    public String getResponseId() { return responseId; }
    public String getAgentId() { return agentId; }
    public RunStatus getStatus() { return status; }
    public void setStatus(RunStatus status) { this.status = status; }
    public List<Future<?>> getScheduledTasks() { return scheduledTasks; }
    public String nextModelCallId() { return runId + "_m" + modelCallSeq.incrementAndGet(); }
    public String nextToolCallId() { return runId + "_t" + toolCallSeq.incrementAndGet(); }
}
