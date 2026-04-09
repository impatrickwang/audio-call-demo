package com.demo.textcall.simulation;

import com.demo.textcall.core.model.FaultConfig;
import com.demo.textcall.simulation.model.RunState;
import com.demo.textcall.simulation.model.RunStatus;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledExecutorService;

@Component
public class RunManager {

    private final ScenarioEngine scenarioEngine;
    private final ScheduledExecutorService executor;
    private final Map<String, RunState> runs = new ConcurrentHashMap<>();
    private final Map<String, EventScheduler> schedulers = new ConcurrentHashMap<>();
    private final long responseTimeoutMs;

    public RunManager(ScenarioEngine scenarioEngine,
                      ScheduledExecutorService executor,
                      @Value("${textcall.response-timeout-ms:10000}") long responseTimeoutMs) {
        this.scenarioEngine = scenarioEngine;
        this.executor = executor;
        this.responseTimeoutMs = responseTimeoutMs;
    }

    public RunState startRun(String sessionId, String turnId, String responseId,
                             String agentId, String userText, FaultConfig faultConfig,
                             AgentEventListener listener) {
        String runId = "run_" + UUID.randomUUID().toString().substring(0, 8);
        RunState run = new RunState(runId, sessionId, turnId, responseId, agentId);
        runs.put(runId, run);

        var steps = scenarioEngine.getScenario(agentId);
        var scheduler = new EventScheduler(run, faultConfig, listener, executor, responseTimeoutMs);
        schedulers.put(runId, scheduler);

        scheduler.execute(steps);
        return run;
    }

    public void cancelRun(String runId) {
        var scheduler = schedulers.get(runId);
        if (scheduler != null) {
            scheduler.requestCancel();
        }
    }

    public RunState getRunState(String runId) {
        return runs.get(runId);
    }
}
