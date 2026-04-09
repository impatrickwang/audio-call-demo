package com.demo.textcall.controller;

import com.demo.textcall.core.ConversationGateway;
import com.demo.textcall.core.SessionManager;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.BinaryMessage;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.nio.ByteBuffer;

import java.net.URI;
import java.util.Map;

@Component
public class SessionWebSocketHandler extends TextWebSocketHandler {

    private static final Logger log = LoggerFactory.getLogger(SessionWebSocketHandler.class);

    private final SessionManager sessionManager;
    private final ConversationGateway gateway;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public SessionWebSocketHandler(SessionManager sessionManager, ConversationGateway gateway) {
        this.sessionManager = sessionManager;
        this.gateway = gateway;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession wsSession) {
        String sessionId = extractSessionId(wsSession.getUri());
        if (sessionId == null) {
            log.warn("Could not extract sessionId from URI: {}", wsSession.getUri());
            return;
        }

        // Verify session exists
        try {
            sessionManager.requireSession(sessionId);
        } catch (IllegalArgumentException e) {
            log.warn("WS connection for unknown sessionId={}", sessionId);
            return;
        }

        gateway.registerWebSocket(sessionId, wsSession);
        log.info("WS connected sessionId={}", sessionId);

        // Push session.opened
        gateway.pushMessage(sessionId, Map.of(
                "type", "session.opened",
                "sessionId", sessionId,
                "ts", System.currentTimeMillis(),
                "payload", Map.of(
                        "agentId", sessionManager.requireSession(sessionId).getAgentId(),
                        "status", "OPENED"
                )
        ));
    }

    @Override
    protected void handleTextMessage(WebSocketSession wsSession, TextMessage message) {
        String sessionId = extractSessionId(wsSession.getUri());
        if (sessionId == null) return;

        try {
            JsonNode root = objectMapper.readTree(message.getPayload());
            String type = root.path("type").asText();
            JsonNode payload = root.path("payload");

            switch (type) {
                case "user.message" -> {
                    String text = payload.path("text").asText();
                    sessionManager.handleUserMessage(sessionId, text);
                }
                case "audio.stream.start" -> sessionManager.handleAudioStreamStart(sessionId);
                case "audio.vad_start" -> sessionManager.handleVadStart(sessionId);
                case "audio.vad_end" -> sessionManager.handleVadEnd(sessionId);
                case "session.close" -> sessionManager.closeSession(sessionId);
                default -> log.warn("Unknown WS message type={} sessionId={}", type, sessionId);
            }
        } catch (IllegalStateException e) {
            gateway.pushMessage(sessionId, Map.of(
                    "type", "error",
                    "sessionId", sessionId,
                    "ts", System.currentTimeMillis(),
                    "payload", Map.of("code", e.getMessage(), "message", e.getMessage())
            ));
        } catch (Exception e) {
            log.error("Error handling WS message sessionId={}", sessionId, e);
            gateway.pushMessage(sessionId, Map.of(
                    "type", "error",
                    "sessionId", sessionId,
                    "ts", System.currentTimeMillis(),
                    "payload", Map.of("code", "INTERNAL_ERROR", "message", "internal error")
            ));
        }
    }

    @Override
    protected void handleBinaryMessage(WebSocketSession wsSession, BinaryMessage message) {
        String sessionId = extractSessionId(wsSession.getUri());
        if (sessionId == null) return;
        ByteBuffer buf = message.getPayload();
        if (buf.remaining() < 8) {
            log.warn("Binary frame too short ({} bytes) sessionId={}", buf.remaining(), sessionId);
            return;
        }
        int seqNum = buf.getInt();
        // clientTs (4B low32 bits) — read but not used on server side
        buf.getInt();
        long serverArrivalTs = System.currentTimeMillis();
        // Extract PCM payload for VAD audio buffering
        byte[] pcm = null;
        if (buf.remaining() > 0) {
            pcm = new byte[buf.remaining()];
            buf.get(pcm);
        }
        sessionManager.handleAudioFrame(sessionId, seqNum, serverArrivalTs, pcm);
    }

    @Override
    public void afterConnectionClosed(WebSocketSession wsSession, CloseStatus status) {
        String sessionId = extractSessionId(wsSession.getUri());
        if (sessionId != null) {
            log.info("WS disconnected sessionId={} status={}", sessionId, status);
            sessionManager.closeSession(sessionId);
        }
    }

    private String extractSessionId(URI uri) {
        if (uri == null) return null;
        String path = uri.getPath();
        // Path: /ws/sessions/{sessionId}
        String prefix = "/ws/sessions/";
        if (path.startsWith(prefix)) {
            return path.substring(prefix.length());
        }
        return null;
    }
}
