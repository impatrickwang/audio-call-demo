package com.demo.textcall.simulation;

import com.demo.textcall.core.model.AgentEvent;

@FunctionalInterface
public interface AgentEventListener {
    void onEvent(AgentEvent event);
}
