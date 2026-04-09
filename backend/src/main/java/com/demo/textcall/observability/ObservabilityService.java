package com.demo.textcall.observability;

import com.demo.textcall.core.ConversationGateway;
import com.demo.textcall.core.TtsProcessor;
import com.demo.textcall.core.model.AgentEvent;
import com.demo.textcall.core.model.TurnState;
import com.demo.textcall.observability.model.Span;
import com.demo.textcall.observability.model.SpanStatus;
import com.demo.textcall.observability.model.TraceEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Records spans and events to TraceStore and pushes them over WebSocket.
 *
 * Span ID scheme:
 *   turn     -> sp-turn-{turnId}
 *   response -> sp-resp-{responseId}
 *   agent    -> sp-agent-{responseId}
 *   model    -> sp-model-{modelCallId}
 *   tool     -> sp-tool-{toolCallId}
 *   cancel   -> sp-cancel-{responseId}
 *
 * traceId = trace-{turnId}
 */
@Component
public class ObservabilityService {

    private static final Logger log = LoggerFactory.getLogger(ObservabilityService.class);

    private final TraceStore traceStore;
    private final MetricsStore metricsStore;
    private final ConversationGateway gateway;
    private final AtomicLong eventSeq = new AtomicLong(0);

    // responseId -> context needed to create child spans and compute metrics
    private final Map<String, ResponseContext> responseContexts = new ConcurrentHashMap<>();

    public ObservabilityService(TraceStore traceStore, MetricsStore metricsStore, ConversationGateway gateway) {
        this.traceStore = traceStore;
        this.metricsStore = metricsStore;
        this.gateway = gateway;
    }

    // ── Turn / Response lifecycle ────────────────────────────────────────────

    // ── Request (VAD + ASR) lifecycle ────────────────────────────────────────

    /** Called at vad_start: creates turn, request, and vad spans together. */
    public void onRequestStarted(com.demo.textcall.core.model.RequestState req, String agentId) {
        String sessionId = req.getSessionId();
        String turnId = req.getTurnId();
        String traceId = req.getTraceId();
        long ts = req.getVadStartTs();

        // turn span (root)
        var turnAttrs = baseAttrs(sessionId, turnId, null, agentId, null);
        createAndPushSpan("sp-turn-" + turnId, null, traceId, "turn", turnAttrs, ts, sessionId);

        // request span (child of turn)
        var reqAttrs = baseAttrs(sessionId, turnId, null, agentId, null);
        createAndPushSpan("sp-req-" + turnId, "sp-turn-" + turnId, traceId, "request", reqAttrs, ts, sessionId);

        // vad span (child of request)
        var vadAttrs = baseAttrs(sessionId, turnId, null, agentId, null);
        createAndPushSpan("sp-vad-" + turnId, "sp-req-" + turnId, traceId, "vad", vadAttrs, ts, sessionId);
    }

    /** Called when first asr.partial arrives: creates asr span and records the partial event. */
    public void onAsrPartial(com.demo.textcall.core.model.RequestState req, String agentId, String text, int seq, long ts) {
        String sessionId = req.getSessionId();
        String turnId = req.getTurnId();
        String traceId = req.getTraceId();
        String asrSpanId = "sp-asr-" + turnId;

        // Create asr span on first partial
        if (req.getPartialCount() == 1) {
            var asrAttrs = baseAttrs(sessionId, turnId, null, agentId, null);
            createAndPushSpan(asrSpanId, "sp-req-" + turnId, traceId, "asr", asrAttrs, ts, sessionId);
        }

        var eventAttrs = baseAttrs(sessionId, turnId, null, agentId, null);
        eventAttrs.put("text", text);
        eventAttrs.put("seq", String.valueOf(seq));
        recordEvent(traceId, asrSpanId, "asr.partial", eventAttrs, ts);
    }

    /** Called at vad_end: ends the vad span. */
    public void onVadEnd(com.demo.textcall.core.model.RequestState req, long vadEndTs) {
        endAndPushSpan("sp-vad-" + req.getTurnId(), SpanStatus.COMPLETED, vadEndTs, req.getSessionId());
    }

    /** Called at asr.final: ends asr and request spans, records asr_latency event, writes metrics. */
    public void onRequestCompleted(com.demo.textcall.core.model.RequestState req, String agentId) {
        String sessionId = req.getSessionId();
        String turnId = req.getTurnId();
        String traceId = req.getTraceId();
        long asrFinalTs = req.getAsrFinalTs();

        // Ensure asr span exists (in case no partials were emitted)
        Span asrSpan = traceStore.getSpan("sp-asr-" + turnId);
        if (asrSpan == null) {
            long startTs = req.getVadEndTs() > 0 ? req.getVadEndTs() : asrFinalTs;
            var asrAttrs = baseAttrs(sessionId, turnId, null, agentId, null);
            createAndPushSpan("sp-asr-" + turnId, "sp-req-" + turnId, traceId, "asr", asrAttrs, startTs, sessionId);
        }

        endAndPushSpan("sp-asr-" + turnId, SpanStatus.COMPLETED, asrFinalTs, sessionId);
        endAndPushSpan("sp-req-" + turnId, SpanStatus.COMPLETED, asrFinalTs, sessionId);

        // asr_latency key event on request span
        long vadEndTs = req.getVadEndTs();
        long latencyMs = vadEndTs > 0 ? asrFinalTs - vadEndTs : 0;
        var latencyAttrs = baseAttrs(sessionId, turnId, null, agentId, null);
        latencyAttrs.put("latencyMs", String.valueOf(latencyMs));
        recordEvent(traceId, "sp-req-" + turnId, "asr_latency", latencyAttrs, asrFinalTs);

        // metrics
        metricsStore.record("asr_latency_ms", latencyMs,
                Map.of("sessionId", sessionId, "agentId", agentId));
        if (req.getFirstPartialTs() > 0) {
            long streamingLag = req.getFirstPartialTs() - req.getVadStartTs();
            metricsStore.record("asr_streaming_lag_ms", streamingLag,
                    Map.of("sessionId", sessionId, "agentId", agentId));
        }
    }

    // ── Turn / Response lifecycle ────────────────────────────────────────────

    public void onTurnCreated(TurnState turn, String sessionId) {
        String traceId = "trace-" + turn.getTurnId();
        String spanId = "sp-turn-" + turn.getTurnId();
        var attrs = baseAttrs(sessionId, turn.getTurnId(), null, null, null);
        createAndPushSpan(spanId, null, traceId, "turn", attrs, turn.getCreatedAt(), sessionId);
    }

    public void onResponseCreated(String sessionId, String turnId, String responseId, String agentId, long createdAt) {
        String traceId = "trace-" + turnId;
        String spanId = "sp-resp-" + responseId;
        String parentSpanId = "sp-turn-" + turnId;
        var attrs = baseAttrs(sessionId, turnId, responseId, agentId, null);
        createAndPushSpan(spanId, parentSpanId, traceId, "response", attrs, createdAt, sessionId);

        responseContexts.put(responseId, new ResponseContext(sessionId, turnId, traceId, agentId, createdAt));
    }

    // ── Agent events ─────────────────────────────────────────────────────────

    public void onAgentEvent(AgentEvent event) {
        String responseId = event.getResponseId();
        ResponseContext ctx = responseContexts.get(responseId);
        if (ctx == null) return;

        switch (event.getType()) {
            case "agent.started" -> onAgentStarted(event, ctx);
            case "agent.first_token" -> {
                recordEvent(ctx.traceId, "sp-agent-" + responseId,
                        "agent.first_token", agentAttrs(ctx, event), event.getTs());
                // response_first_token_ms: from response created to first visible token
                metricsStore.record("response_first_token_ms",
                        event.getTs() - ctx.createdAt,
                        Map.of("sessionId", ctx.sessionId, "agentId", ctx.agentId));
            }
            case "model.started" -> onModelStarted(event, ctx);
            case "model.first_token" -> {
                recordEvent(ctx.traceId, "sp-model-" + event.getModelCallId(),
                        "model.first_token", modelAttrs(ctx, event), event.getTs());
                // model_first_token_ms: from model span start to first token
                Span modelSpan = traceStore.getSpan("sp-model-" + event.getModelCallId());
                if (modelSpan != null) {
                    metricsStore.record("model_first_token_ms",
                            event.getTs() - modelSpan.getStartTs(),
                            Map.of("sessionId", ctx.sessionId, "agentId", ctx.agentId,
                                    "modelName", event.getModelName() != null ? event.getModelName() : ""));
                }
            }
            case "model.completed" -> {
                Span modelSpan = traceStore.getSpan("sp-model-" + event.getModelCallId());
                if (modelSpan != null && event.getOutputTokenCount() != null) {
                    long durationMs = event.getTs() - modelSpan.getStartTs();
                    if (durationMs > 0) {
                        metricsStore.record("model_token_rate",
                                event.getOutputTokenCount() * 1000.0 / durationMs,
                                Map.of("sessionId", ctx.sessionId, "agentId", ctx.agentId,
                                        "modelName", event.getModelName() != null ? event.getModelName() : ""));
                    }
                }
                endAndPushSpan("sp-model-" + event.getModelCallId(),
                        SpanStatus.COMPLETED, event.getTs(), ctx.sessionId);
            }
            case "tool.started" -> onToolStarted(event, ctx);
            case "tool.completed" -> {
                Span toolSpan = traceStore.getSpan("sp-tool-" + event.getToolCallId());
                if (toolSpan != null) {
                    metricsStore.record("tool_latency_ms",
                            event.getTs() - toolSpan.getStartTs(),
                            Map.of("sessionId", ctx.sessionId, "agentId", ctx.agentId,
                                    "toolName", event.getToolName() != null ? event.getToolName() : ""));
                }
                endAndPushSpan("sp-tool-" + event.getToolCallId(),
                        SpanStatus.COMPLETED, event.getTs(), ctx.sessionId);
            }
            case "agent.completed" -> onAgentCompleted(event, ctx);
            case "agent.canceled" -> {
                metricsStore.increment("response_canceled_count",
                        Map.of("sessionId", ctx.sessionId, "agentId", ctx.agentId));
                onAgentCanceled(event, ctx);
            }
            case "agent.timeout" -> {
                metricsStore.increment("response_timeout_count",
                        Map.of("sessionId", ctx.sessionId, "agentId", ctx.agentId));
                onAgentTimeout(event, ctx);
            }
        }
    }

    public void onLateEventDropped(AgentEvent event) {
        ResponseContext ctx = responseContexts.get(event.getResponseId());
        String traceId = ctx != null ? ctx.traceId : "unknown";
        String spanId = ctx != null ? "sp-resp-" + event.getResponseId() : null;
        var attrs = new HashMap<String, String>();
        attrs.put("sessionId", event.getSessionId());
        attrs.put("responseId", event.getResponseId());
        attrs.put("droppedEventType", event.getType());
        if (event.getModelCallId() != null) attrs.put("modelCallId", event.getModelCallId());
        if (event.getToolCallId() != null) attrs.put("toolCallId", event.getToolCallId());
        recordEvent(traceId, spanId, "late_event_dropped", attrs, event.getTs());
        metricsStore.increment("late_event_dropped_count",
                Map.of("sessionId", event.getSessionId(),
                        "agentId", ctx != null ? ctx.agentId : ""));
    }

    public void onCancelRequested(String sessionId, String turnId, String responseId, String agentId) {
        ResponseContext ctx = responseContexts.get(responseId);
        if (ctx == null) return;
        String spanId = "sp-cancel-" + responseId;
        String parentSpanId = "sp-resp-" + responseId;
        var attrs = baseAttrs(sessionId, turnId, responseId, agentId, null);
        createAndPushSpan(spanId, parentSpanId, ctx.traceId, "response.cancel", attrs,
                System.currentTimeMillis(), sessionId);
        recordEvent(ctx.traceId, spanId, "cancel_requested", attrs, System.currentTimeMillis());
    }

    public void onCancelCompleted(String responseId, SpanStatus status) {
        ResponseContext ctx = responseContexts.get(responseId);
        if (ctx == null) return;
        long now = System.currentTimeMillis();
        endAndPushSpan("sp-cancel-" + responseId, status, now, ctx.sessionId);
        endAndPushSpan("sp-resp-" + responseId, SpanStatus.CANCELED, now, ctx.sessionId);
        // Close any dangling model/tool spans for this response
        closeRunningChildSpans(responseId, SpanStatus.CANCELED, now, ctx.sessionId);
    }

    public void onTimeoutCompleted(String responseId) {
        ResponseContext ctx = responseContexts.get(responseId);
        if (ctx == null) return;
        long now = System.currentTimeMillis();
        endAndPushSpan("sp-agent-" + responseId, SpanStatus.TIMEOUT, now, ctx.sessionId);
        endAndPushSpan("sp-resp-" + responseId, SpanStatus.TIMEOUT, now, ctx.sessionId);
        // Close any dangling model/tool spans for this response
        closeRunningChildSpans(responseId, SpanStatus.TIMEOUT, now, ctx.sessionId);
    }

    /** Close any RUNNING model or tool spans that belong to this response (missed due to cancel/timeout). */
    private void closeRunningChildSpans(String responseId, SpanStatus status, long now, String sessionId) {
        traceStore.getSpansBySession(sessionId).stream()
                .filter(s -> responseId.equals(s.getAttributes().get("responseId")))
                .filter(s -> s.getStatus() == SpanStatus.RUNNING)
                .filter(s -> s.getName().equals("model") || s.getName().equals("tool"))
                .forEach(s -> endAndPushSpan(s.getSpanId(), status, now, sessionId));
    }

    // ── Private helpers ───────────────────────────────────────────────────────

    private void onAgentStarted(AgentEvent event, ResponseContext ctx) {
        String spanId = "sp-agent-" + event.getResponseId();
        String parentSpanId = "sp-resp-" + event.getResponseId();
        var attrs = agentAttrs(ctx, event);
        createAndPushSpan(spanId, parentSpanId, ctx.traceId, "agent", attrs, event.getTs(), ctx.sessionId);
    }

    private void onModelStarted(AgentEvent event, ResponseContext ctx) {
        String spanId = "sp-model-" + event.getModelCallId();
        String parentSpanId = "sp-agent-" + event.getResponseId();
        var attrs = modelAttrs(ctx, event);
        createAndPushSpan(spanId, parentSpanId, ctx.traceId, "model", attrs, event.getTs(), ctx.sessionId);
    }

    private void onToolStarted(AgentEvent event, ResponseContext ctx) {
        String spanId = "sp-tool-" + event.getToolCallId();
        String parentSpanId = "sp-agent-" + event.getResponseId();
        var attrs = toolAttrs(ctx, event);
        createAndPushSpan(spanId, parentSpanId, ctx.traceId, "tool", attrs, event.getTs(), ctx.sessionId);
    }

    private void onAgentCompleted(AgentEvent event, ResponseContext ctx) {
        endAndPushSpan("sp-agent-" + event.getResponseId(), SpanStatus.COMPLETED, event.getTs(), ctx.sessionId);

        Span ttsSpan = traceStore.getSpan("sp-tts-" + event.getResponseId());
        if (ttsSpan == null) {
            // No TTS (disabled or empty response): close response+turn now.
            endAndPushSpan("sp-resp-" + event.getResponseId(), SpanStatus.COMPLETED, event.getTs(), ctx.sessionId);
            endAndPushSpan("sp-turn-" + ctx.turnId, SpanStatus.COMPLETED, event.getTs(), ctx.sessionId);
        }
        // If TTS exists (RUNNING or already ended): response+turn are handled by onTtsEnded.
        // Do NOT touch them here — avoids overwriting CANCELED set by a barge-in that already fired.
    }

    private void onAgentCanceled(AgentEvent event, ResponseContext ctx) {
        endAndPushSpan("sp-agent-" + event.getResponseId(), SpanStatus.CANCELED, event.getTs(), ctx.sessionId);
        endAndPushSpan("sp-turn-" + ctx.turnId, SpanStatus.CANCELED, event.getTs(), ctx.sessionId);
        onCancelCompleted(event.getResponseId(), SpanStatus.COMPLETED);
    }

    private void onAgentTimeout(AgentEvent event, ResponseContext ctx) {
        endAndPushSpan("sp-turn-" + ctx.turnId, SpanStatus.TIMEOUT, event.getTs(), ctx.sessionId);
        onTimeoutCompleted(event.getResponseId());
    }

    private void createAndPushSpan(String spanId, String parentSpanId, String traceId,
                                    String name, Map<String, String> attrs,
                                    long startTs, String sessionId) {
        var span = new Span(spanId, parentSpanId, traceId, name, attrs, startTs);
        traceStore.upsertSpan(span);
        pushSpanUpsert(sessionId, span);
    }

    private void endAndPushSpan(String spanId, SpanStatus status, long endTs, String sessionId) {
        Span span = traceStore.getSpan(spanId);
        if (span == null) return;
        span.setStatus(status);
        span.setEndTs(endTs);
        traceStore.upsertSpan(span);
        pushSpanUpsert(sessionId, span);
    }

    private void recordEvent(String traceId, String spanId, String name,
                              Map<String, String> attrs, long ts) {
        String eventId = "evt-" + eventSeq.incrementAndGet();
        var event = new TraceEvent(eventId, traceId, spanId, name, attrs, ts);
        traceStore.addEvent(event);
        String sessionId = attrs.get("sessionId");
        if (sessionId != null) {
            pushTraceEvent(sessionId, event);
        }
    }

    private void pushSpanUpsert(String sessionId, Span span) {
        gateway.pushMessage(sessionId, Map.of(
                "type", "trace.span.upsert",
                "sessionId", sessionId,
                "ts", System.currentTimeMillis(),
                "payload", spanToMap(span)
        ));
    }

    private void pushTraceEvent(String sessionId, TraceEvent event) {
        var payload = new HashMap<String, Object>();
        payload.put("eventId", event.getEventId());
        payload.put("traceId", event.getTraceId());
        payload.put("spanId", event.getSpanId());
        payload.put("name", event.getName());
        payload.put("attributes", event.getAttributes());
        payload.put("ts", event.getTs());
        gateway.pushMessage(sessionId, Map.of(
                "type", "trace.event",
                "sessionId", sessionId,
                "ts", System.currentTimeMillis(),
                "payload", payload
        ));
    }

    private Map<String, Object> spanToMap(Span span) {
        var m = new HashMap<String, Object>();
        m.put("spanId", span.getSpanId());
        m.put("parentSpanId", span.getParentSpanId());
        m.put("traceId", span.getTraceId());
        m.put("name", span.getName());
        m.put("status", span.getStatus().name());
        m.put("attributes", span.getAttributes());
        m.put("startTs", span.getStartTs());
        m.put("endTs", span.getEndTs());
        return m;
    }

    private Map<String, String> baseAttrs(String sessionId, String turnId, String responseId, String agentId, String extra) {
        var m = new HashMap<String, String>();
        m.put("sessionId", sessionId);
        if (turnId != null) m.put("turnId", turnId);
        if (responseId != null) m.put("responseId", responseId);
        if (agentId != null) m.put("agentId", agentId);
        return m;
    }

    private Map<String, String> agentAttrs(ResponseContext ctx, AgentEvent event) {
        var m = baseAttrs(ctx.sessionId, ctx.turnId, event.getResponseId(), ctx.agentId, null);
        m.put("runId", event.getRunId());
        return m;
    }

    private Map<String, String> modelAttrs(ResponseContext ctx, AgentEvent event) {
        var m = agentAttrs(ctx, event);
        if (event.getModelCallId() != null) m.put("modelCallId", event.getModelCallId());
        if (event.getModelName() != null) m.put("modelName", event.getModelName());
        return m;
    }

    private Map<String, String> toolAttrs(ResponseContext ctx, AgentEvent event) {
        var m = agentAttrs(ctx, event);
        if (event.getToolCallId() != null) m.put("toolCallId", event.getToolCallId());
        if (event.getToolName() != null) m.put("toolName", event.getToolName());
        return m;
    }

    // ── TTS lifecycle ─────────────────────────────────────────────────────────

    /** Called when first text delta arrives: creates tts span under response span. */
    public void onTtsStarted(TtsProcessor tts) {
        String spanId = "sp-tts-" + tts.getResponseId();
        String parentSpanId = "sp-resp-" + tts.getResponseId();
        var attrs = baseAttrs(tts.getSessionId(), tts.getTurnId(), tts.getResponseId(), tts.getAgentId(), null);
        createAndPushSpan(spanId, parentSpanId, tts.getTraceId(), "tts", attrs, tts.getFirstTextDeltaTs(), tts.getSessionId());
        // Push tts.started JSON message
        gateway.pushMessage(tts.getSessionId(), Map.of(
                "type", "tts.started",
                "sessionId", tts.getSessionId(),
                "ts", System.currentTimeMillis(),
                "payload", Map.of("responseId", tts.getResponseId(), "turnId", tts.getTurnId())
        ));
    }

    /** Called when first audio chunk is sent: records tts_first_audio_latency event. */
    public void onTtsFirstChunk(TtsProcessor tts) {
        long latencyMs = tts.getFirstChunkSentTs() - tts.getFirstTextDeltaTs();
        var attrs = baseAttrs(tts.getSessionId(), tts.getTurnId(), tts.getResponseId(), tts.getAgentId(), null);
        attrs.put("latencyMs", String.valueOf(latencyMs));
        recordEvent(tts.getTraceId(), "sp-tts-" + tts.getResponseId(), "tts_first_audio_latency", attrs, tts.getFirstChunkSentTs());
        metricsStore.record("tts_first_audio_latency_ms", latencyMs,
                Map.of("sessionId", tts.getSessionId(), "agentId", tts.getAgentId()));
        // E2E: VAD end → first audio sent (only when vadEndTs is known)
        long vadEndTs = tts.getVadEndTs();
        if (vadEndTs > 0) {
            long e2eMs = tts.getFirstChunkSentTs() - vadEndTs;
            metricsStore.record("e2e_first_audio_ms", e2eMs,
                    Map.of("sessionId", tts.getSessionId(), "agentId", tts.getAgentId()));
        }
    }

    /** Called when a TTS chunk is delivered late (actual > expected by threshold). */
    public void onTtsChunkDelay(TtsProcessor tts, int seq, long delayMs, long expectedTs, long actualTs) {
        var attrs = baseAttrs(tts.getSessionId(), tts.getTurnId(), tts.getResponseId(), tts.getAgentId(), null);
        attrs.put("seq", String.valueOf(seq));
        attrs.put("delayMs", String.valueOf(delayMs));
        attrs.put("expectedTs", String.valueOf(expectedTs));
        attrs.put("actualTs", String.valueOf(actualTs));
        recordEvent(tts.getTraceId(), "sp-tts-" + tts.getResponseId(), "tts_chunk_delay", attrs, actualTs);
        metricsStore.record("tts_chunk_delay_ms", delayMs,
                Map.of("sessionId", tts.getSessionId(), "agentId", tts.getAgentId()));
    }

    /** Called when TTS stops (either completed or barge-in). Ends tts span and writes metrics. */
    public void onTtsEnded(TtsProcessor tts, boolean bargeIn) {
        long now = System.currentTimeMillis();
        SpanStatus finalStatus = bargeIn ? SpanStatus.CANCELED : SpanStatus.COMPLETED;
        String spanId = "sp-tts-" + tts.getResponseId();
        Span ttsSpan = traceStore.getSpan(spanId);

        if (ttsSpan != null) {
            // Update span attributes with delay info
            if (tts.isHasChunkDelay()) {
                ttsSpan.getAttributes().put("hasChunkDelay", "true");
                ttsSpan.getAttributes().put("maxChunkDelayMs", String.valueOf(tts.getMaxChunkDelayMs()));
            }
            if (bargeIn) {
                ttsSpan.getAttributes().put("barge_in", "true");
            }
            // In-time ratio attributes
            if (tts.getChunksTotal() > 0) {
                double ratio = (double) tts.getChunksInTime() / tts.getChunksTotal();
                ttsSpan.getAttributes().put("inTimeRatio", String.format("%.3f", ratio));
                ttsSpan.getAttributes().put("chunksInTime", String.valueOf(tts.getChunksInTime()));
                ttsSpan.getAttributes().put("chunksTotal", String.valueOf(tts.getChunksTotal()));
            }
            endAndPushSpan(spanId, finalStatus, now, tts.getSessionId());
        }

        // Always propagate TTS outcome to response and turn spans
        endAndPushSpan("sp-resp-" + tts.getResponseId(), finalStatus, now, tts.getSessionId());
        endAndPushSpan("sp-turn-" + tts.getTurnId(), finalStatus, now, tts.getSessionId());

        // Record barge_in event on response span
        if (bargeIn) {
            var attrs = baseAttrs(tts.getSessionId(), tts.getTurnId(), tts.getResponseId(), tts.getAgentId(), null);
            attrs.put("chunksSent", String.valueOf(tts.getChunksSent()));
            recordEvent(tts.getTraceId(), "sp-resp-" + tts.getResponseId(), "barge_in", attrs, now);
            metricsStore.increment("barge_in_count",
                    Map.of("sessionId", tts.getSessionId(), "agentId", tts.getAgentId()));
        }

        // Metrics
        if (tts.getFirstTextDeltaTs() > 0) {
            metricsStore.record("tts_duration_ms", now - tts.getFirstTextDeltaTs(),
                    Map.of("sessionId", tts.getSessionId(), "agentId", tts.getAgentId()));
        }
        if (tts.getChunksTotal() > 0) {
            double ratio = (double) tts.getChunksInTime() / tts.getChunksTotal();
            metricsStore.record("tts_in_time_ratio", ratio,
                    Map.of("sessionId", tts.getSessionId(), "agentId", tts.getAgentId()));
        }

        // Push tts.ended / tts.interrupted JSON message
        String msgType = bargeIn ? "tts.interrupted" : "tts.ended";
        gateway.pushMessage(tts.getSessionId(), Map.of(
                "type", msgType,
                "sessionId", tts.getSessionId(),
                "ts", now,
                "payload", Map.of(
                        "responseId", tts.getResponseId(),
                        "turnId", tts.getTurnId(),
                        "chunksSent", tts.getChunksSent()
                )
        ));
    }

    private record ResponseContext(String sessionId, String turnId, String traceId, String agentId, long createdAt) {}
}
