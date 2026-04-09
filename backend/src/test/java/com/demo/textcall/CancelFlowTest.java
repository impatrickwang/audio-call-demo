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

class CancelFlowTest {

    private SessionManager sessionManager;
    private SessionRuntimeStore store;
    private ScheduledExecutorService executor;

    @BeforeEach
    void setUp() {
        store = new SessionRuntimeStore();
        ConversationGateway gateway = new ConversationGateway();
        ScenarioEngine scenarioEngine = new ScenarioEngine();
        executor = Executors.newScheduledThreadPool(4);
        RunManager runManager = new RunManager(scenarioEngine, executor, 10000L);
        AtomicReference<FaultConfig> faultConfigHolder = new AtomicReference<>(new FaultConfig());
        TraceStore traceStore = new TraceStore();
        MetricsStore metricsStore = new MetricsStore(10000L);
        ObservabilityService observability = new ObservabilityService(traceStore, metricsStore, gateway);
        ResponseArbiter arbiter = new ResponseArbiter(observability);

        sessionManager = new SessionManager(store, gateway, runManager, executor,
                faultConfigHolder, observability, arbiter, metricsStore, 5000L);
    }

    @AfterEach
    void tearDown() { executor.shutdown(); }

    @Test
    void sendSecondMessage_cancelsFirstResponse() throws InterruptedException {
        SessionState session = sessionManager.createSession("simple-chat");
        String sessionId = session.getSessionId();

        sessionManager.handleUserMessage(sessionId, "第一条消息");
        Thread.sleep(300); // let first response start streaming

        // Capture first response id before sending second message
        session = store.get(sessionId);
        String firstResponseId = session.getActiveResponseId();
        assertNotNull(firstResponseId);

        // Send second message — should cancel the first
        sessionManager.handleUserMessage(sessionId, "第二条消息");

        // Immediately after, first response should be CANCELING or already CANCELED
        session = store.get(sessionId);
        ResponseState firstResp = session.getResponses().get(firstResponseId);
        assertTrue(
                firstResp.getStatus() == ResponseStatus.CANCELING ||
                firstResp.getStatus() == ResponseStatus.CANCELED,
                "First response should be CANCELING or CANCELED, was: " + firstResp.getStatus()
        );

        // Second response should be active
        assertNotEquals(firstResponseId, session.getActiveResponseId());

        // Wait for second response to complete
        Thread.sleep(3000);
        session = store.get(sessionId);
        ResponseState secondResp = session.getResponses().get(session.getActiveResponseId());
        assertEquals(ResponseStatus.COMPLETED, secondResp.getStatus());

        // First response should now be CANCELED (cancel ack received)
        firstResp = session.getResponses().get(firstResponseId);
        assertEquals(ResponseStatus.CANCELED, firstResp.getStatus());
    }

    @Test
    void rapidThreeMessages_onlyThirdCompletes() throws InterruptedException {
        SessionState session = sessionManager.createSession("simple-chat");
        String sessionId = session.getSessionId();

        sessionManager.handleUserMessage(sessionId, "消息1");
        Thread.sleep(100);
        String resp1Id = store.get(sessionId).getActiveResponseId();

        sessionManager.handleUserMessage(sessionId, "消息2");
        Thread.sleep(100);
        String resp2Id = store.get(sessionId).getActiveResponseId();

        sessionManager.handleUserMessage(sessionId, "消息3");
        String resp3Id = store.get(sessionId).getActiveResponseId();

        assertNotEquals(resp1Id, resp2Id);
        assertNotEquals(resp2Id, resp3Id);

        // Wait for completion
        Thread.sleep(3000);

        session = store.get(sessionId);
        assertEquals(ResponseStatus.CANCELED, session.getResponses().get(resp1Id).getStatus());
        assertEquals(ResponseStatus.CANCELED, session.getResponses().get(resp2Id).getStatus());
        assertEquals(ResponseStatus.COMPLETED, session.getResponses().get(resp3Id).getStatus());
    }

    @Test
    void cancelTimeout_transitionsToCancel() throws InterruptedException {
        store = new SessionRuntimeStore();
        ConversationGateway gateway = new ConversationGateway();
        ScenarioEngine scenarioEngine = new ScenarioEngine();
        executor = Executors.newScheduledThreadPool(4);
        // Use tool-chat with an injected extra tool delay so the first response runs long
        // and the cancel ack arrives late naturally.
        RunManager runManager = new RunManager(scenarioEngine, executor, 30000L);
        AtomicReference<FaultConfig> faultConfigHolder = new AtomicReference<>(
                new FaultConfig(0, 0, 3000, false, false));
        TraceStore traceStore = new TraceStore();
        MetricsStore metricsStore = new MetricsStore(10000L);
        ObservabilityService observability = new ObservabilityService(traceStore, metricsStore, gateway);
        ResponseArbiter arbiter = new ResponseArbiter(observability);

        // Very short cancel timeout (500ms) so we can test the timeout path quickly
        SessionManager shortTimeoutManager = new SessionManager(store, gateway, runManager, executor,
                faultConfigHolder, observability, arbiter, metricsStore, 500L);

        SessionState session = shortTimeoutManager.createSession("tool-chat");
        String sessionId = session.getSessionId();

        shortTimeoutManager.handleUserMessage(sessionId, "触发慢工具");
        Thread.sleep(400); // let it get to the tool phase

        String resp1Id = store.get(sessionId).getActiveResponseId();
        shortTimeoutManager.handleUserMessage(sessionId, "打断");

        // Wait for cancel timeout (500ms) + margin
        Thread.sleep(1000);

        session = store.get(sessionId);
        ResponseState resp1 = session.getResponses().get(resp1Id);
        assertEquals(ResponseStatus.CANCELED, resp1.getStatus(),
                "Should be CANCELED by timeout, was: " + resp1.getStatus());
    }
}
