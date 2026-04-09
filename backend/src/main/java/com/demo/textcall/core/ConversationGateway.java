package com.demo.textcall.core;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.BinaryMessage;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class ConversationGateway {

    private static final Logger log = LoggerFactory.getLogger(ConversationGateway.class);

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final Map<String, ConcurrentWebSocketSessionDecorator> sessions = new ConcurrentHashMap<>();

    public void registerWebSocket(String sessionId, WebSocketSession wsSession) {
        var decorated = new ConcurrentWebSocketSessionDecorator(wsSession, 5000, 65536);
        sessions.put(sessionId, decorated);
    }

    public void unregisterWebSocket(String sessionId) {
        sessions.remove(sessionId);
    }

    public void pushMessage(String sessionId, Object payload) {
        var ws = sessions.get(sessionId);
        if (ws == null || !ws.isOpen()) return;
        try {
            String json = objectMapper.writeValueAsString(payload);
            ws.sendMessage(new TextMessage(json));
        } catch (Exception e) {
            log.warn("Failed to push WS message to session={}", sessionId, e);
        }
    }

    public void pushBinary(String sessionId, byte[] data) {
        var ws = sessions.get(sessionId);
        if (ws == null || !ws.isOpen()) return;
        try {
            ws.sendMessage(new BinaryMessage(data));
        } catch (Exception e) {
            log.warn("Failed to push WS binary to session={}", sessionId, e);
        }
    }
}
