package com.demo.textcall;

import com.demo.textcall.core.model.AgentEvent;
import com.demo.textcall.core.model.FaultConfig;
import com.demo.textcall.simulation.EventScheduler;
import com.demo.textcall.simulation.ScenarioEngine;
import com.demo.textcall.simulation.model.RunState;
import com.demo.textcall.simulation.model.RunStatus;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;

import static org.junit.jupiter.api.Assertions.*;

class EventSchedulerTest {

    private ScheduledExecutorService executor;
    private ScenarioEngine scenarioEngine;

    @BeforeEach
    void setUp() {
        executor = Executors.newScheduledThreadPool(4);
        scenarioEngine = new ScenarioEngine();
    }

    @AfterEach
    void tearDown() {
        executor.shutdown();
    }

    @Test
    void simpleChatScenario_emitsExpectedEventSequence() throws InterruptedException {
        List<AgentEvent> events = new ArrayList<>();
        RunState run = new RunState("run_1", "sess_1", "turn_1", "resp_1", "simple-chat");
        var scheduler = new EventScheduler(run, new FaultConfig(), events::add, executor, 10000L);

        scheduler.execute(scenarioEngine.getScenario("simple-chat"));

        // simple-chat: 14 tokens at 100ms intervals, 200ms first token delay
        // Total ~1.8s, give 4s
        Thread.sleep(4000);

        List<String> types = events.stream().map(AgentEvent::getType).toList();

        assertTrue(types.contains("agent.started"));
        assertTrue(types.contains("agent.first_token"));
        assertTrue(types.contains("model.started"));
        assertTrue(types.contains("model.first_token"));
        assertTrue(types.stream().filter(t -> t.equals("model.token")).count() >= 1);
        assertTrue(types.contains("model.completed"));
        assertTrue(types.contains("agent.completed"));

        assertEquals(RunStatus.COMPLETED, run.getStatus());

        // agent.started should be first
        assertEquals("agent.started", types.get(0));
        // agent.completed should be last
        assertEquals("agent.completed", types.get(types.size() - 1));
    }

    @Test
    void cancel_withoutLateEvents_emitsAgentCanceled() throws InterruptedException {
        List<AgentEvent> events = new ArrayList<>();
        RunState run = new RunState("run_2", "sess_1", "turn_1", "resp_1", "simple-chat");
        var scheduler = new EventScheduler(run, new FaultConfig(), events::add, executor, 10000L);

        scheduler.execute(scenarioEngine.getScenario("simple-chat"));
        Thread.sleep(300); // let a few tokens come in
        scheduler.requestCancel();

        Thread.sleep(500); // wait for cancel ack

        List<String> types = events.stream().map(AgentEvent::getType).toList();
        assertTrue(types.contains("agent.canceled"));
        assertFalse(types.contains("agent.completed"));
        assertEquals(RunStatus.CANCELED, run.getStatus());
    }

    @Test
    void cancel_withLateEvents_emitsLateTokensThenCanceled() throws InterruptedException {
        List<AgentEvent> events = new ArrayList<>();
        RunState run = new RunState("run_3", "sess_1", "turn_1", "resp_1", "simple-chat");
        FaultConfig fc = new FaultConfig(0, 0, 0, true, false);
        var scheduler = new EventScheduler(run, fc, events::add, executor, 10000L);

        scheduler.execute(scenarioEngine.getScenario("simple-chat"));
        Thread.sleep(300);
        scheduler.requestCancel();

        Thread.sleep(1000);

        List<String> types = events.stream().map(AgentEvent::getType).toList();

        // Should have late tokens
        long lateTokens = events.stream()
                .filter(e -> "model.token".equals(e.getType())
                        && e.getTextDelta() != null
                        && e.getTextDelta().startsWith("[late_"))
                .count();
        assertEquals(3, lateTokens);
        assertTrue(types.contains("agent.canceled"));
        assertEquals(RunStatus.CANCELED, run.getStatus());
    }

    @Test
    void forceTimeout_emitsAgentTimeout() throws InterruptedException {
        List<AgentEvent> events = new ArrayList<>();
        RunState run = new RunState("run_4", "sess_1", "turn_1", "resp_1", "simple-chat");
        FaultConfig fc = new FaultConfig(0, 0, 0, false, true);
        // Use short timeout for test
        var scheduler = new EventScheduler(run, fc, events::add, executor, 500L);

        scheduler.execute(scenarioEngine.getScenario("simple-chat"));
        Thread.sleep(1000);

        List<String> types = events.stream().map(AgentEvent::getType).toList();
        assertTrue(types.contains("agent.timeout"));
        assertFalse(types.contains("agent.completed"));
        assertEquals(RunStatus.TIMEOUT, run.getStatus());
    }

    @Test
    void toolChatScenario_onlyLastModelEmitsVisibleTokens() throws InterruptedException {
        List<AgentEvent> events = new ArrayList<>();
        RunState run = new RunState("run_tc", "sess_1", "turn_1", "resp_1", "tool-chat");
        var scheduler = new EventScheduler(run, new FaultConfig(), events::add, executor, 30000L);

        scheduler.execute(scenarioEngine.getScenario("tool-chat"));

        // tool-chat: 6 tokens + 800ms tool + 9 tokens. Give plenty of headroom.
        Thread.sleep(5000);

        assertEquals(RunStatus.COMPLETED, run.getStatus());

        // Both ModelSteps should have lifecycle events (started/first_token/completed) for tracing.
        long modelStarted = events.stream().filter(e -> "model.started".equals(e.getType())).count();
        long modelCompleted = events.stream().filter(e -> "model.completed".equals(e.getType())).count();
        long modelFirstToken = events.stream().filter(e -> "model.first_token".equals(e.getType())).count();
        assertEquals(2, modelStarted, "both models should emit model.started");
        assertEquals(2, modelCompleted, "both models should emit model.completed");
        assertEquals(2, modelFirstToken, "both models should emit model.first_token");

        // Tool events still flow.
        assertTrue(events.stream().anyMatch(e -> "tool.started".equals(e.getType())));
        assertTrue(events.stream().anyMatch(e -> "tool.completed".equals(e.getType())));

        // Only the last model's text tokens should be visible — first model is silent.
        // Pre-tool tokens that would have been emitted by the silent model:
        List<String> silentTokens = List.of("好的，", "我来", "查询一下", "宁德时代", "的", "最新行情。");
        for (String t : silentTokens) {
            assertFalse(
                    events.stream().anyMatch(e -> "model.token".equals(e.getType()) && t.equals(e.getTextDelta())),
                    "silent first model should not emit token: " + t);
        }

        // Last model's tokens should all be present.
        List<String> visibleTokens = List.of("根据", "最新数据，", "宁德时代（300750）", "今日", "上涨", "3.2%，",
                "当前价格", "为", "201.32元。");
        for (String t : visibleTokens) {
            assertTrue(
                    events.stream().anyMatch(e -> "model.token".equals(e.getType()) && t.equals(e.getTextDelta())),
                    "visible last model should emit token: " + t);
        }

        // Total visible model.token count == only last model's token count.
        long modelTokenCount = events.stream().filter(e -> "model.token".equals(e.getType())).count();
        assertEquals(visibleTokens.size(), modelTokenCount);

        // agent.first_token should fire exactly once, and only after the tool resolves
        // (i.e. anchored to the last model's first token, not the silent first model).
        List<String> typesInOrder = events.stream().map(AgentEvent::getType).toList();
        long agentFirstTokenCount = typesInOrder.stream().filter("agent.first_token"::equals).count();
        assertEquals(1, agentFirstTokenCount);
        int agentFirstTokenIdx = typesInOrder.indexOf("agent.first_token");
        int toolCompletedIdx = typesInOrder.indexOf("tool.completed");
        assertTrue(toolCompletedIdx >= 0 && agentFirstTokenIdx > toolCompletedIdx,
                "agent.first_token should come after tool.completed (was idx " + agentFirstTokenIdx
                        + " vs tool.completed idx " + toolCompletedIdx + ")");
    }

    @Test
    void extraFirstTokenDelay_slowsFirstToken() throws InterruptedException {
        List<AgentEvent> events = new ArrayList<>();
        RunState run = new RunState("run_5", "sess_1", "turn_1", "resp_1", "simple-chat");
        // 500ms extra first-token delay, base is 200ms → expect first token at ~700ms
        FaultConfig fc = new FaultConfig(500, 0, 0, false, false);
        var scheduler = new EventScheduler(run, fc, events::add, executor, 30000L);

        long start = System.currentTimeMillis();
        scheduler.execute(scenarioEngine.getScenario("simple-chat"));

        Thread.sleep(1500);

        boolean hasFirstToken = events.stream().anyMatch(e -> "model.first_token".equals(e.getType()));
        long elapsed = System.currentTimeMillis() - start;

        assertTrue(hasFirstToken, "Should have received first token by now");
        assertTrue(elapsed >= 700, "First token should be delayed by at least 700ms, was: " + elapsed);

        executor.shutdown();
    }

    @Test
    void extraTokenInterval_slowsTokenRate() throws InterruptedException {
        List<AgentEvent> events = new ArrayList<>();
        RunState run = new RunState("run_6", "sess_1", "turn_1", "resp_1", "simple-chat");
        // 300ms extra per token interval (base 100ms → 400ms/token)
        FaultConfig fc = new FaultConfig(0, 300, 0, false, false);
        var scheduler = new EventScheduler(run, fc, events::add, executor, 30000L);

        long start = System.currentTimeMillis();
        scheduler.execute(scenarioEngine.getScenario("simple-chat"));

        // After 1s: base scenario would emit ~8 tokens (200ms TTFT + 100ms*8=1000ms)
        // With 300ms extra interval: only ~2 tokens (200ms TTFT + 400ms*2=1000ms)
        Thread.sleep(1200);

        long tokenCount = events.stream().filter(e -> "model.token".equals(e.getType())).count();
        assertTrue(tokenCount <= 4, "Slow token rate should emit fewer tokens in 1.2s, got: " + tokenCount);

        executor.shutdown();
    }
}
