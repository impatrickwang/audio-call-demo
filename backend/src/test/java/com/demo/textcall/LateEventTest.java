package com.demo.textcall;

import com.demo.textcall.core.ConversationGateway;
import com.demo.textcall.core.ResponseArbiter;
import com.demo.textcall.core.SessionManager;
import com.demo.textcall.core.model.*;
import com.demo.textcall.observability.MetricsStore;
import com.demo.textcall.observability.ObservabilityService;
import com.demo.textcall.observability.TraceStore;
import com.demo.textcall.simulation.RunManager;
import com.demo.textcall.simulation.ScenarioEngine;
import com.demo.textcall.store.SessionRuntimeStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class LateEventTest {

    private SessionManager sessionManager;
    private SessionRuntimeStore store;
    private TraceStore traceStore;
    private ScheduledExecutorService executor;

    @BeforeEach
    void setUp() {
        store = new SessionRuntimeStore();
        traceStore = new TraceStore();
        ConversationGateway gateway = new ConversationGateway();
        ScenarioEngine scenarioEngine = new ScenarioEngine();
        executor = Executors.newScheduledThreadPool(4);
        RunManager runManager = new RunManager(scenarioEngine, executor, 10000L);
        AtomicReference<FaultConfig> faultConfigHolder = new AtomicReference<>(
                new FaultConfig(0, 0, 0, true, false)  // emitLateEventsAfterCancel=true
        );
        MetricsStore metricsStore = new MetricsStore(10000L);
        ObservabilityService observability = new ObservabilityService(traceStore, metricsStore, gateway);
        ResponseArbiter arbiter = new ResponseArbiter(observability);
        sessionManager = new SessionManager(store, gateway, runManager, executor,
                faultConfigHolder, observability, arbiter, metricsStore, 5000L);
    }

    @AfterEach
    void tearDown() { executor.shutdown(); }

    @Test
    void lateEventsAfterCancel_recordedAsDropped() throws InterruptedException {
        SessionState session = sessionManager.createSession("simple-chat");
        String sessionId = session.getSessionId();

        sessionManager.handleUserMessage(sessionId, "第一条");
        Thread.sleep(350); // let some tokens arrive

        String resp1Id = store.get(sessionId).getActiveResponseId();

        // Send second message — triggers cancel + late events
        sessionManager.handleUserMessage(sessionId, "第二条");

        // Wait for late events to be emitted and processed (late events come 200-600ms after cancel)
        Thread.sleep(1500);

        // Verify late_event_dropped events in trace store
        var events = traceStore.getEventsBySession(sessionId);
        long droppedCount = events.stream()
                .filter(e -> "late_event_dropped".equals(e.getName()))
                .count();

        assertTrue(droppedCount > 0,
                "Expected late_event_dropped events in trace, found: " + droppedCount +
                ", total events: " + events.size());

        // First response must be CANCELED
        session = store.get(sessionId);
        assertEquals(ResponseStatus.CANCELED, session.getResponses().get(resp1Id).getStatus());
    }

    @Test
    void toolChat_traceContainsModelAndToolSpans() throws InterruptedException {
        SessionState session = sessionManager.createSession("tool-chat");
        String sessionId = session.getSessionId();

        sessionManager.handleUserMessage(sessionId, "查一下宁德时代");

        // tool-chat: model1 + tool(800ms) + model2 ≈ ~2.5s total, give 5s
        Thread.sleep(5000);

        var spans = traceStore.getSpansBySession(sessionId);
        var spanNames = spans.stream().map(s -> s.getName()).toList();

        assertTrue(spanNames.contains("turn"), "Should have turn span");
        assertTrue(spanNames.contains("response"), "Should have response span");
        assertTrue(spanNames.contains("agent"), "Should have agent span");
        assertTrue(spanNames.contains("model"), "Should have model span");
        assertTrue(spanNames.contains("tool"), "Should have tool span");

        // Verify tool span has correct attributes
        var toolSpan = spans.stream().filter(s -> "tool".equals(s.getName())).findFirst();
        assertTrue(toolSpan.isPresent());
        assertEquals("get_stock_price", toolSpan.get().getAttributes().get("toolName"));

        // Verify span hierarchy
        var agentSpan = spans.stream().filter(s -> "agent".equals(s.getName())).findFirst();
        assertTrue(agentSpan.isPresent());
        var responseSpan = spans.stream().filter(s -> "response".equals(s.getName())).findFirst();
        assertTrue(responseSpan.isPresent());
        assertEquals(responseSpan.get().getSpanId(), agentSpan.get().getParentSpanId());
    }
}
