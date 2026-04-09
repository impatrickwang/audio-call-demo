package com.demo.textcall;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.ResponseEntity;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.handler.AbstractWebSocketHandler;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class WebSocketIntegrationTest {

    @LocalServerPort
    private int port;

    private final TestRestTemplate restTemplate = new TestRestTemplate();
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void fullFlow_createSession_connectWs_sendMessage_receiveStreamingResponse() throws Exception {
        // 1. Create session
        ResponseEntity<Map> createResp = restTemplate.postForEntity(
                "http://localhost:" + port + "/api/sessions",
                Map.of("agentId", "simple-chat"),
                Map.class
        );
        assertEquals(200, createResp.getStatusCode().value());
        String sessionId = (String) createResp.getBody().get("sessionId");
        assertNotNull(sessionId);
        assertEquals("OPENED", createResp.getBody().get("status"));

        // 2. Connect WebSocket
        List<String> receivedMessages = new ArrayList<>();
        CountDownLatch completedLatch = new CountDownLatch(1);
        CountDownLatch connectedLatch = new CountDownLatch(1);

        var wsClient = new StandardWebSocketClient();
        var handler = new AbstractWebSocketHandler() {
            WebSocketSession session;

            @Override
            public void afterConnectionEstablished(WebSocketSession s) {
                this.session = s;
                connectedLatch.countDown();
            }

            @Override
            protected void handleTextMessage(WebSocketSession s, TextMessage message) throws Exception {
                String payload = message.getPayload();
                receivedMessages.add(payload);
                JsonNode node = objectMapper.readTree(payload);
                if ("response.completed".equals(node.path("type").asText())) {
                    completedLatch.countDown();
                }
            }
        };

        wsClient.execute(handler, "ws://localhost:" + port + "/ws/sessions/" + sessionId);
        assertTrue(connectedLatch.await(3, TimeUnit.SECONDS), "WS should connect");

        // Wait for session.opened
        Thread.sleep(100);

        // 3. Send user message
        String userMsg = objectMapper.writeValueAsString(Map.of(
                "type", "user.message",
                "sessionId", sessionId,
                "ts", System.currentTimeMillis(),
                "payload", Map.of("text", "宁德时代今天怎么样？")
        ));
        handler.session.sendMessage(new TextMessage(userMsg));

        // 4. Wait for response.completed (simple-chat ~1.8s, give 5s)
        assertTrue(completedLatch.await(5, TimeUnit.SECONDS), "Should receive response.completed");

        // 5. Verify message sequence
        List<String> types = receivedMessages.stream()
                .map(m -> {
                    try { return objectMapper.readTree(m).path("type").asText(); }
                    catch (Exception e) { return ""; }
                }).toList();

        assertTrue(types.contains("session.opened"), "Should receive session.opened");
        assertTrue(types.contains("response.started"), "Should receive response.started");
        assertTrue(types.stream().anyMatch(t -> t.equals("response.text.delta")), "Should receive text deltas");
        assertTrue(types.contains("response.completed"), "Should receive response.completed");

        // response.started before response.completed
        int startedIdx = types.indexOf("response.started");
        int completedIdx = types.lastIndexOf("response.completed");
        assertTrue(startedIdx < completedIdx);

        // 6. Verify responseId consistency
        String responseStartedId = null;
        String responseCompletedId = null;
        for (String msg : receivedMessages) {
            JsonNode node = objectMapper.readTree(msg);
            if ("response.started".equals(node.path("type").asText())) {
                responseStartedId = node.path("payload").path("responseId").asText();
            }
            if ("response.completed".equals(node.path("type").asText())) {
                responseCompletedId = node.path("payload").path("responseId").asText();
            }
        }
        assertEquals(responseStartedId, responseCompletedId, "responseId must match");
    }
}
