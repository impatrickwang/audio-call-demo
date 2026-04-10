package com.demo.textcall.core;

import com.demo.textcall.core.model.*;
import com.demo.textcall.observability.ObservabilityService;
import com.demo.textcall.observability.model.SpanStatus;
import com.demo.textcall.simulation.RunManager;
import com.demo.textcall.store.SessionRuntimeStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import com.demo.textcall.observability.MetricsStore;

@Component
public class SessionManager {

    private static final Logger log = LoggerFactory.getLogger(SessionManager.class);

    /** PCM frames loaded from tts.pcm (24kHz mono 16-bit, 960 bytes each). */
    private static final List<byte[]> TTS_PCM_FRAMES = loadTtsPcmFrames();

    private static List<byte[]> loadTtsPcmFrames() {
        try (InputStream is = SessionManager.class.getClassLoader().getResourceAsStream("tts.pcm")) {
            if (is == null) {
                log.warn("tts.pcm not found in classpath");
                return List.of();
            }
            byte[] all = is.readAllBytes();
            int frameSize = 960;
            List<byte[]> frames = new ArrayList<>();
            for (int i = 0; i + frameSize <= all.length; i += frameSize) {
                byte[] frame = new byte[frameSize];
                System.arraycopy(all, i, frame, 0, frameSize);
                frames.add(frame);
            }
            log.info("Loaded tts.pcm: {} bytes, {} frames", all.length, frames.size());
            return List.copyOf(frames);
        } catch (IOException e) {
            log.error("Failed to load tts.pcm", e);
            return List.of();
        }
    }

    private final SessionRuntimeStore store;
    private final ConversationGateway gateway;
    private final RunManager runManager;
    private final ScheduledExecutorService executor;
    private final AtomicReference<FaultConfig> faultConfigHolder;
    private final ObservabilityService observability;
    private final ResponseArbiter arbiter;
    private final MetricsStore metricsStore;
    private final long cancelTimeoutMs;

    public SessionManager(SessionRuntimeStore store,
                          ConversationGateway gateway,
                          RunManager runManager,
                          ScheduledExecutorService executor,
                          AtomicReference<FaultConfig> faultConfigHolder,
                          ObservabilityService observability,
                          ResponseArbiter arbiter,
                          MetricsStore metricsStore,
                          @Value("${textcall.cancel-timeout-ms:5000}") long cancelTimeoutMs) {
        this.store = store;
        this.gateway = gateway;
        this.runManager = runManager;
        this.executor = executor;
        this.faultConfigHolder = faultConfigHolder;
        this.observability = observability;
        this.arbiter = arbiter;
        this.metricsStore = metricsStore;
        this.cancelTimeoutMs = cancelTimeoutMs;
    }

    public SessionState createSession(String agentId) {
        String sessionId = "sess_" + UUID.randomUUID().toString().substring(0, 8);
        SessionState session = new SessionState(sessionId, agentId);
        store.put(session);
        log.info("Session created sessionId={} agentId={}", sessionId, agentId);
        return session;
    }

    public void handleUserMessage(String sessionId, String text) {
        SessionState session = requireSession(sessionId);

        String turnId;
        String responseId;
        String oldResponseId = null;
        String oldRunId = null;
        String oldTurnId = null;
        FaultConfig faultConfig;

        session.lock();
        try {
            if (session.getStatus() == SessionStatus.CLOSED) {
                throw new IllegalStateException("SESSION_CLOSED");
            }

            turnId = "turn_" + UUID.randomUUID().toString().substring(0, 8);
            responseId = "resp_" + UUID.randomUUID().toString().substring(0, 8);

            TurnState turn = new TurnState(turnId, sessionId, text);
            turn.setResponseId(responseId);
            session.getTurns().put(turnId, turn);

            ResponseState response = new ResponseState(responseId, sessionId, turnId, session.getAgentId());
            session.getResponses().put(responseId, response);

            // Cancel old active response if present
            oldResponseId = session.getActiveResponseId();
            if (oldResponseId != null) {
                ResponseState oldResponse = session.getResponses().get(oldResponseId);
                if (oldResponse != null &&
                        (oldResponse.getStatus() == ResponseStatus.CREATED ||
                         oldResponse.getStatus() == ResponseStatus.STREAMING)) {
                    oldResponse.setStatus(ResponseStatus.CANCELING);
                    oldRunId = oldResponse.getRunId();
                    oldTurnId = oldResponse.getTurnId();
                    scheduleCancelTimeout(sessionId, oldResponseId);
                    log.info("Canceling old response responseId={}", oldResponseId);
                }
            }

            faultConfig = faultConfigHolder.get();
            session.setActiveTurnId(turnId);
            session.setActiveResponseId(responseId);
        } finally {
            session.unlock();
        }

        // Record cancel in observability (outside lock)
        if (oldRunId != null) {
            observability.onCancelRequested(sessionId, oldTurnId, oldResponseId, session.getAgentId());
            runManager.cancelRun(oldRunId);
        }

        // Record new turn and response spans
        TurnState turn = session.getTurns().get(turnId);
        observability.onTurnCreated(turn, sessionId);
        observability.onResponseCreated(sessionId, turnId, responseId, session.getAgentId(),
                session.getResponses().get(responseId).getCreatedAt());

        // Start new run
        String finalResponseId = responseId;
        String finalTurnId = turnId;
        var runState = runManager.startRun(sessionId, turnId, responseId, session.getAgentId(),
                text, faultConfig, event -> handleAgentEvent(event));

        // Store runId in response
        session.lock();
        try {
            ResponseState response = session.getResponses().get(finalResponseId);
            if (response != null) response.setRunId(runState.getRunId());
        } finally {
            session.unlock();
        }

        gateway.pushMessage(sessionId, buildWsMsg("response.started", sessionId, Map.of(
                "turnId", turnId,
                "responseId", responseId
        )));

        log.info("New turn started sessionId={} turnId={} responseId={}", sessionId, turnId, responseId);
    }

    // ── Voice / ASR path ─────────────────────────────────────────────────────

    /** Called when frontend sends audio.stream.start. Initialises ASR+delivery tracking. */
    public void handleAudioStreamStart(String sessionId) {
        SessionState session = store.get(sessionId);
        if (session == null) return;

        AudioDeliveryTracker tracker = new AudioDeliveryTracker(sessionId, session.getAgentId(), metricsStore, executor);
        AsrProcessor asr = new AsrProcessor(
                sessionId, executor,
                () -> faultConfigHolder.get().getAsrStreamingLagMs(),
                () -> faultConfigHolder.get().getAsrLatencyMs(),
                this::handleAsrPartial,
                this::handleAsrFinal
        );
        session.setAudioDeliveryTracker(tracker);
        session.setAsrProcessor(asr);
        log.info("Audio stream started sessionId={}", sessionId);
    }

    /** Called for each binary audio frame. No lock needed — purely additive metrics. */
    public void handleAudioFrame(String sessionId, int seqNum, long serverArrivalTs, byte[] pcm) {
        SessionState session = store.get(sessionId);
        if (session == null) return;
        AudioDeliveryTracker tracker = session.getAudioDeliveryTracker();
        if (tracker != null) tracker.onFrame(seqNum, serverArrivalTs);
        AsrProcessor asr = session.getAsrProcessor();
        if (asr != null) {
            asr.onAudioChunk();
            // Buffer PCM for TTS replay when VAD is active
            if (asr.isVadActive() && pcm != null) {
                session.bufferVadAudio(pcm);
            }
        }
    }

    /** Called when frontend sends audio.vad_start. Immediately cancels active response/TTS, creates turn + request spans. */
    public void handleVadStart(String sessionId) {
        SessionState session = requireSession(sessionId);
        long now = System.currentTimeMillis();

        String turnId;
        RequestState request;
        String oldResponseId = null;
        String oldRunId = null;
        String oldTurnId = null;
        TtsProcessor oldTts = null;

        session.lock();
        try {
            if (session.getStatus() == SessionStatus.CLOSED) return;

            // Barge-in: immediately cancel active response and TTS
            oldResponseId = session.getActiveResponseId();
            if (oldResponseId != null) {
                ResponseState oldResp = session.getResponses().get(oldResponseId);
                if (oldResp != null &&
                        (oldResp.getStatus() == ResponseStatus.CREATED ||
                         oldResp.getStatus() == ResponseStatus.STREAMING)) {
                    oldResp.setStatus(ResponseStatus.CANCELING);
                    oldRunId = oldResp.getRunId();
                    oldTurnId = oldResp.getTurnId();
                    scheduleCancelTimeout(sessionId, oldResponseId);
                }
            }
            oldTts = session.getTtsProcessor();
            session.setTtsProcessor(null);

            turnId = "turn_" + UUID.randomUUID().toString().substring(0, 8);
            TurnState turn = new TurnState(turnId, sessionId, "");
            session.getTurns().put(turnId, turn);
            session.setActiveTurnId(turnId);
            session.setActiveResponseId(null); // cleared; new responseId set at asr.final

            request = new RequestState(sessionId, turnId, now);
            session.getRequests().put(turnId, request);

            AsrProcessor asr = session.getAsrProcessor();
            if (asr != null) asr.onVadStart(now);

        } finally {
            session.unlock();
        }

        // Stop TTS (barge-in = true) outside lock
        if (oldTts != null && !oldTts.isStopped()) {
            oldTts.stop(true);
        }

        // Trigger response cancel
        if (oldRunId != null) {
            observability.onCancelRequested(sessionId, oldTurnId, oldResponseId, session.getAgentId());
            runManager.cancelRun(oldRunId);
        }

        observability.onRequestStarted(request, session.getAgentId());

        gateway.pushMessage(sessionId, buildWsMsg("request.started", sessionId, Map.of(
                "turnId", turnId
        )));
        log.info("VAD start sessionId={} turnId={}", sessionId, turnId);
    }

    /** Called when first asr.partial arrives (from AsrProcessor callback). */
    private void handleAsrPartial(String sessionId, String text) {
        SessionState session = store.get(sessionId);
        if (session == null) return;
        long now = System.currentTimeMillis();

        String turnId;
        RequestState request;
        int seq;

        session.lock();
        try {
            turnId = session.getActiveTurnId();
            if (turnId == null) return;
            request = session.getRequests().get(turnId);
            if (request == null || request.getStatus() == RequestState.RequestStatus.COMPLETED) return;
            if (request.getFirstPartialTs() < 0) request.setFirstPartialTs(now);
            request.incrementPartialCount();
            seq = request.getPartialCount();
        } finally {
            session.unlock();
        }

        observability.onAsrPartial(request, session.getAgentId(), text, seq, now);

        gateway.pushMessage(sessionId, buildWsMsg("request.asr_partial", sessionId, Map.of(
                "turnId", turnId,
                "text", text,
                "seq", seq
        )));
    }

    /** Called when frontend sends audio.vad_end. Ends vad span, schedules asr.final. */
    public void handleVadEnd(String sessionId) {
        SessionState session = store.get(sessionId);
        if (session == null) return;
        long now = System.currentTimeMillis();

        String turnId;
        RequestState request;

        session.lock();
        try {
            turnId = session.getActiveTurnId();
            if (turnId == null) return;
            request = session.getRequests().get(turnId);
            if (request == null) return;
            request.setVadEndTs(now);
            AsrProcessor asr = session.getAsrProcessor();
            if (asr != null) asr.onVadEnd(now);
        } finally {
            session.unlock();
        }

        observability.onVadEnd(request, now);

        log.info("VAD end sessionId={} turnId={}", sessionId, turnId);
    }

    /** Called when asr.final fires (from AsrProcessor scheduled callback). */
    private void handleAsrFinal(String sessionId, String transcript) {
        SessionState session = store.get(sessionId);
        if (session == null) return;
        long now = System.currentTimeMillis();

        String turnId;
        String responseId;
        String oldResponseId = null;
        String oldRunId = null;
        String oldTurnId = null;
        FaultConfig faultConfig;
        RequestState request;

        session.lock();
        try {
            if (session.getStatus() == SessionStatus.CLOSED) return;
            turnId = session.getActiveTurnId();
            if (turnId == null) return;
            request = session.getRequests().get(turnId);
            if (request == null || request.getStatus() == RequestState.RequestStatus.COMPLETED) return;

            request.setAsrFinalTs(now);
            request.setTranscript(transcript);
            request.setStatus(RequestState.RequestStatus.COMPLETED);

            TurnState turn = session.getTurns().get(turnId);
            if (turn != null) turn.setUserText(transcript);

            // Cancel old active response if present
            oldResponseId = session.getActiveResponseId();
            if (oldResponseId != null) {
                ResponseState oldResp = session.getResponses().get(oldResponseId);
                if (oldResp != null &&
                        (oldResp.getStatus() == ResponseStatus.CREATED ||
                         oldResp.getStatus() == ResponseStatus.STREAMING)) {
                    oldResp.setStatus(ResponseStatus.CANCELING);
                    oldRunId = oldResp.getRunId();
                    oldTurnId = oldResp.getTurnId();
                    scheduleCancelTimeout(sessionId, oldResponseId);
                }
            }

            responseId = "resp_" + UUID.randomUUID().toString().substring(0, 8);
            ResponseState response = new ResponseState(responseId, sessionId, turnId, session.getAgentId());
            session.getResponses().put(responseId, response);
            TurnState turn2 = session.getTurns().get(turnId);
            if (turn2 != null) turn2.setResponseId(responseId);
            faultConfig = faultConfigHolder.get();
            session.setActiveResponseId(responseId);
        } finally {
            session.unlock();
        }

        // Complete request spans + metrics (outside lock)
        observability.onRequestCompleted(request, session.getAgentId());

        // Flush audio delivery metrics
        AudioDeliveryTracker tracker = session.getAudioDeliveryTracker();
        if (tracker != null) tracker.flushMetrics();

        if (oldRunId != null) {
            observability.onCancelRequested(sessionId, oldTurnId, oldResponseId, session.getAgentId());
            runManager.cancelRun(oldRunId);
        }

        // Create response spans (reuse existing path)
        observability.onResponseCreated(sessionId, turnId, responseId, session.getAgentId(), now);

        // Create TTS processor for this response (if enabled)
        final String finalResponseId = responseId;
        final String finalTurnId = turnId;
        if (faultConfig.isTtsEnabled()) {
            String traceId = "trace-" + turnId;
            TtsProcessor tts = new TtsProcessor(
                    sessionId, responseId, turnId, traceId, session.getAgentId(), request.getVadEndTs(),
                    gateway, observability, executor,
                    () -> faultConfigHolder.get().getTtsFirstAudioLatencyMs(),
                    () -> faultConfigHolder.get().getTtsChunkIntervalMs(),
                    () -> faultConfigHolder.get().getTtsChunkDelayThresholdMs(),
                    () -> faultConfigHolder.get().getTtsFramesPerChunk(),
                    () -> faultConfigHolder.get().getTtsChunkIntervalJitterMs(),
                    TTS_PCM_FRAMES,
                    finishedTts -> clearTtsProcessor(sessionId, finishedTts)
            );
            session.setTtsProcessor(tts);
        }

        // Start model run
        var runState = runManager.startRun(sessionId, turnId, responseId, session.getAgentId(),
                transcript, faultConfig, event -> handleAgentEvent(event));

        session.lock();
        try {
            ResponseState response = session.getResponses().get(finalResponseId);
            if (response != null) response.setRunId(runState.getRunId());
        } finally {
            session.unlock();
        }

        gateway.pushMessage(sessionId, buildWsMsg("request.completed", sessionId, Map.of(
                "turnId", finalTurnId,
                "transcript", transcript
        )));
        gateway.pushMessage(sessionId, buildWsMsg("response.started", sessionId, Map.of(
                "turnId", finalTurnId,
                "responseId", responseId
        )));
        log.info("ASR final sessionId={} turnId={} responseId={} transcript={}", sessionId, finalTurnId, responseId, transcript);
    }

    public void closeSession(String sessionId) {
        SessionState session = store.get(sessionId);
        if (session == null) return;

        String oldRunId = null;

        session.lock();
        try {
            if (session.getStatus() == SessionStatus.CLOSED) return;
            session.setStatus(SessionStatus.CLOSED);

            String activeResponseId = session.getActiveResponseId();
            if (activeResponseId != null) {
                ResponseState resp = session.getResponses().get(activeResponseId);
                if (resp != null &&
                        (resp.getStatus() == ResponseStatus.CREATED ||
                         resp.getStatus() == ResponseStatus.STREAMING)) {
                    resp.setStatus(ResponseStatus.CANCELING);
                    oldRunId = resp.getRunId();
                }
            }
        } finally {
            session.unlock();
        }

        if (oldRunId != null) {
            runManager.cancelRun(oldRunId);
        }

        // Stop audio delivery tracking (flushes final realtime ratio sample)
        AudioDeliveryTracker tracker = session.getAudioDeliveryTracker();
        if (tracker != null) tracker.stop();

        gateway.pushMessage(sessionId, buildWsMsg("session.closed", sessionId, Map.of("status", "CLOSED")));
        gateway.unregisterWebSocket(sessionId);
        log.info("Session closed sessionId={}", sessionId);
    }

    private void handleAgentEvent(AgentEvent event) {
        String sessionId = event.getSessionId();
        SessionState session = store.get(sessionId);
        if (session == null) return;

        // Always record in observability regardless of visibility
        observability.onAgentEvent(event);

        switch (event.getType()) {
            case "model.token" -> handleTokenEvent(session, event);
            case "agent.completed" -> handleCompletedEvent(session, event);
            case "agent.canceled" -> handleCanceledEvent(session, event);
            case "agent.timeout" -> handleTimeoutEvent(session, event);
            case "tool.started" -> handleToolStartedEvent(session, event);
            case "tool.completed" -> handleToolCompletedEvent(session, event);
        }
    }

    private void handleTokenEvent(SessionState session, AgentEvent event) {
        String responseId = event.getResponseId();
        boolean visible;
        long now = System.currentTimeMillis();

        session.lock();
        try {
            ResponseArbiter.Result result = arbiter.arbitrate(session, event);
            if (result == ResponseArbiter.Result.DROPPED) return;

            ResponseState resp = session.getResponses().get(responseId);
            int tokenCount = event.getTokenCount() != null ? event.getTokenCount() : 1;

            if (resp.getStatus() == ResponseStatus.CREATED) {
                resp.setStatus(ResponseStatus.STREAMING);
                resp.setFirstVisibleTokenAt(now);
            }
            resp.appendVisibleText(event.getTextDelta());
            resp.incrementVisibleTokenCount(tokenCount);
            visible = true;
        } finally {
            session.unlock();
        }

        // visible is always true here (early return on DROPPED above)
        int visibleCount;
        session.lock();
        try {
            ResponseState resp = session.getResponses().get(responseId);
            visibleCount = resp != null ? resp.getVisibleTokenCount() : 0;
        } finally {
            session.unlock();
        }

        gateway.pushMessage(session.getSessionId(), buildWsMsg("response.text.delta", session.getSessionId(), Map.of(
                "turnId", event.getTurnId(),
                "responseId", responseId,
                "textDelta", event.getTextDelta(),
                "visibleTokenCount", visibleCount
        )));

        // Route text delta to TTS processor
        TtsProcessor tts = session.getTtsProcessor();
        if (tts != null && responseId.equals(tts.getResponseId()) && !tts.isStopped()) {
            tts.onTextDelta(event.getTextDelta());
        }
    }

    private void handleCompletedEvent(SessionState session, AgentEvent event) {
        String responseId = event.getResponseId();
        boolean shouldNotify;

        session.lock();
        try {
            ResponseState resp = session.getResponses().get(responseId);
            if (resp == null) return;

            if (resp.getStatus() == ResponseStatus.CANCELING) {
                resp.setStatus(ResponseStatus.CANCELED);
                resp.setCanceledAt(System.currentTimeMillis());
                shouldNotify = false;
            } else if (resp.getStatus() == ResponseStatus.CREATED || resp.getStatus() == ResponseStatus.STREAMING) {
                resp.setStatus(ResponseStatus.COMPLETED);
                resp.setCompletedAt(System.currentTimeMillis());
                shouldNotify = responseId.equals(session.getActiveResponseId());
            } else {
                shouldNotify = false;
            }
        } finally {
            session.unlock();
        }

        if (shouldNotify) {
            gateway.pushMessage(session.getSessionId(), buildWsMsg("response.completed", session.getSessionId(), Map.of(
                    "turnId", event.getTurnId(),
                    "responseId", responseId,
                    "status", "COMPLETED"
            )));
        }

        // Stop TTS when response completes or is silently canceled
        TtsProcessor tts = session.getTtsProcessor();
        if (tts != null && responseId.equals(tts.getResponseId()) && !tts.isStopped()) {
            tts.markTextCompleted();
        }
    }

    private void handleCanceledEvent(SessionState session, AgentEvent event) {
        String responseId = event.getResponseId();

        session.lock();
        try {
            ResponseState resp = session.getResponses().get(responseId);
            if (resp == null) return;
            if (resp.getStatus() == ResponseStatus.CANCELING || resp.getStatus() == ResponseStatus.STREAMING) {
                resp.setStatus(ResponseStatus.CANCELED);
                resp.setCanceledAt(System.currentTimeMillis());
            }
        } finally {
            session.unlock();
        }

        gateway.pushMessage(session.getSessionId(), buildWsMsg("response.canceled", session.getSessionId(), Map.of(
                "turnId", event.getTurnId(),
                "responseId", responseId,
                "reason", "barge_in"
        )));

        // Stop TTS if it's still running for this response (already stopped via handleVadStart, but guard here)
        TtsProcessor tts = session.getTtsProcessor();
        if (tts != null && responseId.equals(tts.getResponseId()) && !tts.isStopped()) {
            tts.stop(true);
        }
    }

    private void clearTtsProcessor(String sessionId, TtsProcessor finishedTts) {
        SessionState session = store.get(sessionId);
        if (session == null) return;
        session.lock();
        try {
            TtsProcessor current = session.getTtsProcessor();
            if (current == finishedTts) {
                session.setTtsProcessor(null);
            }
        } finally {
            session.unlock();
        }
    }

    private void handleTimeoutEvent(SessionState session, AgentEvent event) {
        String responseId = event.getResponseId();

        session.lock();
        try {
            ResponseState resp = session.getResponses().get(responseId);
            if (resp == null) return;
            resp.setStatus(ResponseStatus.TIMEOUT);
        } finally {
            session.unlock();
        }

        gateway.pushMessage(session.getSessionId(), buildWsMsg("response.timeout", session.getSessionId(), Map.of(
                "turnId", event.getTurnId(),
                "responseId", responseId,
                "status", "TIMEOUT"
        )));
    }

    private void scheduleCancelTimeout(String sessionId, String responseId) {
        executor.schedule(() -> {
            SessionState session = store.get(sessionId);
            if (session == null) return;
            session.lock();
            try {
                ResponseState resp = session.getResponses().get(responseId);
                if (resp != null && resp.getStatus() == ResponseStatus.CANCELING) {
                    resp.setStatus(ResponseStatus.CANCELED);
                    resp.setCanceledAt(System.currentTimeMillis());
                    log.warn("Cancel timeout fired responseId={}", responseId);
                    // Only close the cancel span via backstop if agent.canceled never arrived
                    observability.onCancelCompleted(responseId, SpanStatus.ERROR);
                }
            } finally {
                session.unlock();
            }
        }, cancelTimeoutMs, TimeUnit.MILLISECONDS);
    }

    public SessionState requireSession(String sessionId) {
        SessionState session = store.get(sessionId);
        if (session == null) throw new IllegalArgumentException("SESSION_NOT_FOUND");
        return session;
    }

    private void handleToolStartedEvent(SessionState session, AgentEvent event) {
        String responseId = event.getResponseId();
        session.lock();
        try {
            ResponseArbiter.Result result = arbiter.arbitrate(session, event);
            if (result == ResponseArbiter.Result.DROPPED) return;
        } finally {
            session.unlock();
        }

        gateway.pushMessage(session.getSessionId(), buildWsMsg("response.tool_call.started", session.getSessionId(), Map.of(
                "turnId", event.getTurnId(),
                "responseId", responseId,
                "toolCallId", event.getToolCallId(),
                "toolName", event.getToolName()
        )));
    }

    private void handleToolCompletedEvent(SessionState session, AgentEvent event) {
        String responseId = event.getResponseId();
        session.lock();
        try {
            ResponseArbiter.Result result = arbiter.arbitrate(session, event);
            if (result == ResponseArbiter.Result.DROPPED) return;
        } finally {
            session.unlock();
        }

        Map<String, Object> payload = new HashMap<>();
        payload.put("turnId", event.getTurnId());
        payload.put("responseId", responseId);
        payload.put("toolCallId", event.getToolCallId());
        payload.put("toolName", event.getToolName());
        payload.put("result", event.getToolResult());
        gateway.pushMessage(session.getSessionId(), buildWsMsg("response.tool_call.completed", session.getSessionId(), payload));
    }

    private Map<String, Object> buildWsMsg(String type, String sessionId, Map<String, Object> payload) {
        Map<String, Object> msg = new HashMap<>();
        msg.put("type", type);
        msg.put("sessionId", sessionId);
        msg.put("ts", System.currentTimeMillis());
        msg.put("payload", payload);
        return msg;
    }
}
