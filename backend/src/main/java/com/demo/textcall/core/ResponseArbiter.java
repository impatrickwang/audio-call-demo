package com.demo.textcall.core;

import com.demo.textcall.core.model.AgentEvent;
import com.demo.textcall.core.model.ResponseStatus;
import com.demo.textcall.core.model.SessionState;
import com.demo.textcall.observability.ObservabilityService;
import org.springframework.stereotype.Component;

/**
 * Determines whether an agent event's content is visible to the user.
 * Must be called while the session lock is held.
 */
@Component
public class ResponseArbiter {

    private final ObservabilityService observabilityService;

    public ResponseArbiter(ObservabilityService observabilityService) {
        this.observabilityService = observabilityService;
    }

    public enum Result { VISIBLE, DROPPED }

    /**
     * Check visibility of a token event. Must be called under session lock.
     * Records late_event_dropped via ObservabilityService when dropping.
     */
    public Result arbitrate(SessionState session, AgentEvent event) {
        String responseId = event.getResponseId();

        if (!responseId.equals(session.getActiveResponseId())) {
            observabilityService.onLateEventDropped(event);
            return Result.DROPPED;
        }

        var resp = session.getResponses().get(responseId);
        if (resp == null) {
            observabilityService.onLateEventDropped(event);
            return Result.DROPPED;
        }

        ResponseStatus status = resp.getStatus();
        if (status != ResponseStatus.CREATED && status != ResponseStatus.STREAMING) {
            observabilityService.onLateEventDropped(event);
            return Result.DROPPED;
        }

        return Result.VISIBLE;
    }
}
