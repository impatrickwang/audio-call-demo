package com.demo.textcall.controller;

import com.demo.textcall.controller.model.CreateSessionRequest;
import com.demo.textcall.core.SessionManager;
import com.demo.textcall.core.model.SessionState;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/sessions")
public class SessionController {

    private final SessionManager sessionManager;

    public SessionController(SessionManager sessionManager) {
        this.sessionManager = sessionManager;
    }

    @PostMapping
    public ResponseEntity<Map<String, Object>> createSession(@RequestBody CreateSessionRequest request) {
        String agentId = request.getAgentId() != null ? request.getAgentId() : "simple-chat";
        SessionState session = sessionManager.createSession(agentId);
        return ResponseEntity.ok(Map.of(
                "sessionId", session.getSessionId(),
                "agentId", session.getAgentId(),
                "status", session.getStatus().name(),
                "createdAt", session.getCreatedAt()
        ));
    }
}
