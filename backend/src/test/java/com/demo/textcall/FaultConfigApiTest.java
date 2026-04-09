package com.demo.textcall;

import com.demo.textcall.core.model.ResponseStatus;
import com.demo.textcall.store.SessionRuntimeStore;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.ResponseEntity;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.handler.AbstractWebSocketHandler;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class FaultConfigApiTest {

    @LocalServerPort int port;
    @Autowired SessionRuntimeStore store;
    private final TestRestTemplate rest = new TestRestTemplate();
    private final ObjectMapper mapper = new ObjectMapper();

    String base() { return "http://localhost:" + port; }

    @Test
    void getFaultConfig_returnsDefaults() {
        ResponseEntity<Map> resp = rest.getForEntity(base() + "/api/fault-config", Map.class);
        assertEquals(200, resp.getStatusCode().value());
        assertEquals(0, resp.getBody().get("extraFirstTokenDelayMs"));
        assertEquals(false, resp.getBody().get("emitLateEventsAfterCancel"));
    }

    @Test
    void putFaultConfig_andGetConfirmsChange() {
        var config = Map.of("extraFirstTokenDelayMs", 1500, "extraToolDelayMs", 0,
                "emitLateEventsAfterCancel", false, "forceTimeout", false);
        rest.put(base() + "/api/fault-config", config);

        ResponseEntity<Map> resp = rest.getForEntity(base() + "/api/fault-config", Map.class);
        assertEquals(1500, resp.getBody().get("extraFirstTokenDelayMs"));

        // Reset
        rest.put(base() + "/api/fault-config",
                Map.of("extraFirstTokenDelayMs", 0, "extraToolDelayMs", 0,
                        "emitLateEventsAfterCancel", false, "forceTimeout", false));
    }

    @Test
    void slowModel_delaysFirstToken() throws Exception {
        // Set 1000ms extra model delay
        rest.put(base() + "/api/fault-config",
                Map.of("extraFirstTokenDelayMs", 1000, "extraToolDelayMs", 0,
                        "emitLateEventsAfterCancel", false, "forceTimeout", false));

        ResponseEntity<Map> sessResp = rest.postForEntity(
                base() + "/api/sessions", Map.of("agentId", "simple-chat"), Map.class);
        String sessionId = (String) sessResp.getBody().get("sessionId");

        List<String> msgs = new ArrayList<>();
        CountDownLatch firstTokenLatch = new CountDownLatch(1);
        CountDownLatch connLatch = new CountDownLatch(1);
        var handler = new AbstractWebSocketHandler() {
            WebSocketSession ws;
            @Override public void afterConnectionEstablished(WebSocketSession s) {
                ws = s; connLatch.countDown();
            }
            @Override protected void handleTextMessage(WebSocketSession s, TextMessage m) throws Exception {
                msgs.add(m.getPayload());
                JsonNode n = mapper.readTree(m.getPayload());
                if ("response.text.delta".equals(n.path("type").asText())) firstTokenLatch.countDown();
            }
        };
        new StandardWebSocketClient().execute(handler, "ws://localhost:" + port + "/ws/sessions/" + sessionId);
        connLatch.await(3, TimeUnit.SECONDS);
        Thread.sleep(100);

        long t0 = System.currentTimeMillis();
        handler.ws.sendMessage(new TextMessage(mapper.writeValueAsString(Map.of(
                "type", "user.message", "sessionId", sessionId, "ts", t0, "payload", Map.of("text", "test")))));

        // first token should arrive after >1000ms
        assertTrue(firstTokenLatch.await(5, TimeUnit.SECONDS));
        long elapsed = System.currentTimeMillis() - t0;
        assertTrue(elapsed >= 1000, "First token should be delayed ≥1000ms, was: " + elapsed);

        // Reset
        rest.put(base() + "/api/fault-config",
                Map.of("extraFirstTokenDelayMs", 0, "extraToolDelayMs", 0,
                        "emitLateEventsAfterCancel", false, "forceTimeout", false));
    }

    @Test
    void forceTimeout_causesTimeoutResponse() throws Exception {
        // Use tool-chat with a very slow tool (15s) so the run outlives the 10s timeout
        rest.put(base() + "/api/fault-config",
                Map.of("extraFirstTokenDelayMs", 0, "extraToolDelayMs", 15000,
                        "emitLateEventsAfterCancel", false, "forceTimeout", true));

        ResponseEntity<Map> sessResp = rest.postForEntity(
                base() + "/api/sessions", Map.of("agentId", "tool-chat"), Map.class);
        String sessionId = (String) sessResp.getBody().get("sessionId");

        List<String> types = new ArrayList<>();
        CountDownLatch timeoutLatch = new CountDownLatch(1);
        CountDownLatch connLatch = new CountDownLatch(1);
        var handler = new AbstractWebSocketHandler() {
            WebSocketSession ws;
            @Override public void afterConnectionEstablished(WebSocketSession s) { ws = s; connLatch.countDown(); }
            @Override protected void handleTextMessage(WebSocketSession s, TextMessage m) throws Exception {
                JsonNode n = mapper.readTree(m.getPayload());
                String t = n.path("type").asText();
                types.add(t);
                if ("response.timeout".equals(t)) timeoutLatch.countDown();
            }
        };
        new StandardWebSocketClient().execute(handler, "ws://localhost:" + port + "/ws/sessions/" + sessionId);
        connLatch.await(3, TimeUnit.SECONDS);
        Thread.sleep(100);

        handler.ws.sendMessage(new TextMessage(mapper.writeValueAsString(Map.of(
                "type", "user.message", "sessionId", sessionId, "ts", System.currentTimeMillis(),
                "payload", Map.of("text", "timeout test")))));

        // Default response-timeout is 10s, wait up to 12s
        assertTrue(timeoutLatch.await(12, TimeUnit.SECONDS), "Should receive response.timeout");
        assertTrue(types.contains("response.timeout"));

        // Verify ResponseState is TIMEOUT
        var session = store.get(sessionId);
        var resp = session.getResponses().values().stream().findFirst().orElseThrow();
        assertEquals(ResponseStatus.TIMEOUT, resp.getStatus());

        // Reset
        rest.put(base() + "/api/fault-config",
                Map.of("extraFirstTokenDelayMs", 0, "extraToolDelayMs", 0,
                        "emitLateEventsAfterCancel", false, "forceTimeout", false));
    }

    @Test
    void metricsOverview_returnsCards() throws Exception {
        // Send a request so there's some data
        ResponseEntity<Map> sessResp = rest.postForEntity(
                base() + "/api/sessions", Map.of("agentId", "simple-chat"), Map.class);
        String sessionId = (String) sessResp.getBody().get("sessionId");

        CountDownLatch completedLatch = new CountDownLatch(1);
        CountDownLatch connLatch = new CountDownLatch(1);
        var handler = new AbstractWebSocketHandler() {
            WebSocketSession ws;
            @Override public void afterConnectionEstablished(WebSocketSession s) { ws = s; connLatch.countDown(); }
            @Override protected void handleTextMessage(WebSocketSession s, TextMessage m) throws Exception {
                JsonNode n = mapper.readTree(m.getPayload());
                if ("response.completed".equals(n.path("type").asText())) completedLatch.countDown();
            }
        };
        new StandardWebSocketClient().execute(handler, "ws://localhost:" + port + "/ws/sessions/" + sessionId);
        connLatch.await(3, TimeUnit.SECONDS);
        Thread.sleep(100);
        handler.ws.sendMessage(new TextMessage(mapper.writeValueAsString(Map.of(
                "type", "user.message", "sessionId", sessionId, "ts", System.currentTimeMillis(),
                "payload", Map.of("text", "test")))));
        completedLatch.await(5, TimeUnit.SECONDS);

        // Query overview
        ResponseEntity<Map> overview = rest.getForEntity(base() + "/api/metrics/overview", Map.class);
        assertEquals(200, overview.getStatusCode().value());
        var cards = (Map<?, ?>) overview.getBody().get("cards");
        assertNotNull(cards);
        assertTrue(cards.containsKey("responseFirstTokenMsP50"));

        // response_first_token_ms should be > 0 since a response completed
        double p50 = ((Number) cards.get("responseFirstTokenMsP50")).doubleValue();
        assertTrue(p50 > 0, "responseFirstTokenMsP50 should be > 0, was: " + p50);
    }

    @Test
    void metricsSeries_returnsData() throws Exception {
        // Ensure some metric data exists first
        ResponseEntity<Map> sessResp = rest.postForEntity(
                base() + "/api/sessions", Map.of("agentId", "simple-chat"), Map.class);
        String sessionId = (String) sessResp.getBody().get("sessionId");

        CountDownLatch completedLatch = new CountDownLatch(1);
        CountDownLatch connLatch = new CountDownLatch(1);
        var handler = new AbstractWebSocketHandler() {
            WebSocketSession ws;
            @Override public void afterConnectionEstablished(WebSocketSession s) { ws = s; connLatch.countDown(); }
            @Override protected void handleTextMessage(WebSocketSession s, TextMessage m) throws Exception {
                JsonNode n = mapper.readTree(m.getPayload());
                if ("response.completed".equals(n.path("type").asText())) completedLatch.countDown();
            }
        };
        new StandardWebSocketClient().execute(handler, "ws://localhost:" + port + "/ws/sessions/" + sessionId);
        connLatch.await(3, TimeUnit.SECONDS);
        Thread.sleep(100);
        handler.ws.sendMessage(new TextMessage(mapper.writeValueAsString(Map.of(
                "type", "user.message", "sessionId", sessionId, "ts", System.currentTimeMillis(),
                "payload", Map.of("text", "test")))));
        completedLatch.await(5, TimeUnit.SECONDS);

        ResponseEntity<Map> series = rest.getForEntity(
                base() + "/api/metrics/series?name=response_first_token_ms", Map.class);
        assertEquals(200, series.getStatusCode().value());
        assertEquals("response_first_token_ms", series.getBody().get("name"));
        var data = (List<?>) series.getBody().get("series");
        assertFalse(data.isEmpty(), "Series should have at least one bucket");
    }
}
