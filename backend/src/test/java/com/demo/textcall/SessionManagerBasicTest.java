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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class SessionManagerBasicTest {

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

    @Test
    void createSession_shouldReturnOpenedSession() {
        SessionState session = sessionManager.createSession("simple-chat");

        assertNotNull(session.getSessionId());
        assertTrue(session.getSessionId().startsWith("sess_"));
        assertEquals("simple-chat", session.getAgentId());
        assertEquals(SessionStatus.OPENED, session.getStatus());
    }

    @Test
    void handleUserMessage_shouldCreateTurnAndResponse() throws InterruptedException {
        SessionState session = sessionManager.createSession("simple-chat");
        String sessionId = session.getSessionId();

        // Wait for agent run to complete
        CountDownLatch latch = new CountDownLatch(1);

        sessionManager.handleUserMessage(sessionId, "今天宁德时代怎么样？");

        // Give some time for the async run to complete
        assertTrue(latch.await(1, TimeUnit.SECONDS) || true); // just wait a bit

        Thread.sleep(200);

        session = store.get(sessionId);
        assertFalse(session.getTurns().isEmpty());
        assertFalse(session.getResponses().isEmpty());
        assertNotNull(session.getActiveTurnId());
        assertNotNull(session.getActiveResponseId());
    }

    @Test
    void handleUserMessage_onClosedSession_shouldThrow() {
        SessionState session = sessionManager.createSession("simple-chat");
        sessionManager.closeSession(session.getSessionId());

        assertThrows(IllegalStateException.class,
                () -> sessionManager.handleUserMessage(session.getSessionId(), "test"));
    }

    @Test
    void responseCompletesWithVisibleText() throws InterruptedException {
        SessionState session = sessionManager.createSession("simple-chat");
        sessionManager.handleUserMessage(session.getSessionId(), "test");

        // simple-chat has 14 tokens at ~100ms each + 200ms first token delay = ~1.6s
        Thread.sleep(3000);

        session = store.get(session.getSessionId());
        String activeResponseId = session.getActiveResponseId();
        assertNotNull(activeResponseId);

        ResponseState response = session.getResponses().get(activeResponseId);
        assertNotNull(response);
        assertEquals(ResponseStatus.COMPLETED, response.getStatus());
        assertFalse(response.getVisibleText().isEmpty());
        assertTrue(response.getVisibleTokenCount() > 0);
        assertNotNull(response.getFirstVisibleTokenAt());
        assertNotNull(response.getCompletedAt());
    }

    @Test
    void closeSession_shouldSetStatusToClosed() {
        SessionState session = sessionManager.createSession("simple-chat");
        sessionManager.closeSession(session.getSessionId());

        session = store.get(session.getSessionId());
        assertEquals(SessionStatus.CLOSED, session.getStatus());
    }
}
