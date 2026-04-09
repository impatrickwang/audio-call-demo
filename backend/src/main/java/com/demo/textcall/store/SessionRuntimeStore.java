package com.demo.textcall.store;

import com.demo.textcall.core.model.SessionState;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class SessionRuntimeStore {

    private final ConcurrentHashMap<String, SessionState> sessions = new ConcurrentHashMap<>();

    public void put(SessionState session) {
        sessions.put(session.getSessionId(), session);
    }

    public SessionState get(String sessionId) {
        return sessions.get(sessionId);
    }

    public Collection<SessionState> all() {
        return sessions.values();
    }
}
