package com.demo.textcall.simulation;

import com.demo.textcall.core.model.AgentEvent;
import com.demo.textcall.core.model.FaultConfig;
import com.demo.textcall.simulation.model.ModelStep;
import com.demo.textcall.simulation.model.RunState;
import com.demo.textcall.simulation.model.RunStatus;
import com.demo.textcall.simulation.model.Step;
import com.demo.textcall.simulation.model.ToolStep;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

public class EventScheduler {

    private static final Logger log = LoggerFactory.getLogger(EventScheduler.class);

    private final RunState run;
    private final FaultConfig faultConfig;
    private final AgentEventListener listener;
    private final ScheduledExecutorService executor;
    private final long responseTimeoutMs;
    private final AtomicBoolean cancelRequested = new AtomicBoolean(false);

    public EventScheduler(RunState run, FaultConfig faultConfig, AgentEventListener listener,
                          ScheduledExecutorService executor, long responseTimeoutMs) {
        this.run = run;
        this.faultConfig = faultConfig;
        this.listener = listener;
        this.executor = executor;
        this.responseTimeoutMs = responseTimeoutMs;
    }

    public void execute(List<Step> steps) {
        run.setStatus(RunStatus.RUNNING);
        emit(buildBase("agent.started").build());

        // Schedule forceTimeout if configured
        if (faultConfig.isForceTimeout()) {
            run.getScheduledTasks().add(executor.schedule(() -> {
                if (run.getStatus() == RunStatus.RUNNING || run.getStatus() == RunStatus.CANCEL_REQUESTED) {
                    run.setStatus(RunStatus.TIMEOUT);
                    cancelAllTasks();
                    emit(buildBase("agent.timeout").build());
                }
            }, responseTimeoutMs, TimeUnit.MILLISECONDS));
        }

        scheduleSteps(steps, 0);
    }

    private void scheduleSteps(List<Step> steps, long offsetMs) {
        long cursor = offsetMs;
        boolean firstVisibleTokenEmitted = false;

        // Find the index of the last ModelStep — only its tokens are visible to the
        // central control (display + TTS). Earlier ModelSteps in a tool-call chain
        // run silently so the user only sees the final answer after tools resolve.
        int lastModelIdx = -1;
        for (int i = 0; i < steps.size(); i++) {
            if (steps.get(i) instanceof ModelStep) lastModelIdx = i;
        }

        for (int stepIdx = 0; stepIdx < steps.size(); stepIdx++) {
            Step step = steps.get(stepIdx);
            if (step instanceof ModelStep ms) {
                String modelCallId = run.nextModelCallId();
                long modelStartAt = cursor;
                final boolean isVisibleModel = (stepIdx == lastModelIdx);

                schedule(modelStartAt, () -> {
                    if (isStopped()) return;
                    emit(buildBase("model.started").modelCallId(modelCallId).modelName(ms.modelName()).build());
                });

                long tokenDelay = cursor + ms.firstTokenDelayMs() + faultConfig.getExtraFirstTokenDelayMs();
                final boolean isFirstVisibleTokenOfRun = isVisibleModel && !firstVisibleTokenEmitted;

                for (int i = 0; i < ms.tokens().size(); i++) {
                    final String token = ms.tokens().get(i);
                    final int idx = i;
                    final long tokenAt = tokenDelay + (long) i * (ms.tokenIntervalMs() + faultConfig.getExtraTokenIntervalMs());
                    final boolean isFirst = (idx == 0);

                    schedule(tokenAt, () -> {
                        if (isStopped()) return;
                        if (isFirst) {
                            emit(buildBase("model.first_token").modelCallId(modelCallId).modelName(ms.modelName()).build());
                            if (isFirstVisibleTokenOfRun) {
                                emit(buildBase("agent.first_token").build());
                            }
                        }
                        if (!isVisibleModel) return; // suppress text delivery for intermediate models
                        emit(buildBase("model.token")
                                .modelCallId(modelCallId)
                                .modelName(ms.modelName())
                                .textDelta(token)
                                .tokenCount(1)
                                .build());
                    });
                }

                long modelEndAt = tokenDelay + (long) ms.tokens().size() * (ms.tokenIntervalMs() + faultConfig.getExtraTokenIntervalMs());
                schedule(modelEndAt, () -> {
                    if (isStopped()) return;
                    emit(buildBase("model.completed")
                            .modelCallId(modelCallId)
                            .modelName(ms.modelName())
                            .outputTokenCount(ms.tokens().size())
                            .build());
                });

                cursor = modelEndAt + 50;
                if (isVisibleModel) firstVisibleTokenEmitted = true;

            } else if (step instanceof ToolStep ts) {
                String toolCallId = run.nextToolCallId();
                long toolStartAt = cursor;
                long toolEndAt = cursor + ts.delayMs() + faultConfig.getExtraToolDelayMs();

                schedule(toolStartAt, () -> {
                    if (isStopped()) return;
                    emit(buildBase("tool.started").toolCallId(toolCallId).toolName(ts.toolName()).build());
                });

                schedule(toolEndAt, () -> {
                    if (isStopped()) return;
                    emit(buildBase("tool.completed")
                            .toolCallId(toolCallId)
                            .toolName(ts.toolName())
                            .toolResult(ts.result())
                            .build());
                });

                cursor = toolEndAt + 50;
            }
        }

        // Schedule agent.completed after all steps
        long completedAt = cursor;
        schedule(completedAt, () -> {
            if (run.getStatus() == RunStatus.RUNNING) {
                run.setStatus(RunStatus.COMPLETED);
                emit(buildBase("agent.completed").build());
            }
        });
    }

    public void requestCancel() {
        if (!cancelRequested.compareAndSet(false, true)) return;

        if (run.getStatus() == RunStatus.RUNNING) {
            run.setStatus(RunStatus.CANCEL_REQUESTED);
        }

        if (faultConfig.isEmitLateEventsAfterCancel()) {
            // Emit 3 late tokens then cancel ack
            String lateModelCallId = "m_late";
            for (int i = 0; i < 3; i++) {
                final int idx = i;
                schedule(200L + idx * 100L, () -> {
                    if (run.getStatus() == RunStatus.CANCEL_REQUESTED) {
                        emit(buildBase("model.token")
                                .modelCallId(lateModelCallId)
                                .modelName("mock-gpt")
                                .textDelta("[late_" + idx + "]")
                                .tokenCount(1)
                                .build());
                    }
                });
            }
            schedule(600, () -> {
                run.setStatus(RunStatus.CANCELED);
                cancelAllTasks();
                emit(buildBase("agent.canceled").build());
            });
        } else {
            schedule(200, () -> {
                run.setStatus(RunStatus.CANCELED);
                cancelAllTasks();
                emit(buildBase("agent.canceled").build());
            });
        }
    }

    private void cancelAllTasks() {
        for (var task : run.getScheduledTasks()) {
            task.cancel(false);
        }
    }

    private boolean isStopped() {
        RunStatus s = run.getStatus();
        return s == RunStatus.CANCELED || s == RunStatus.TIMEOUT || s == RunStatus.CANCEL_REQUESTED;
    }

    private void schedule(long delayMs, Runnable task) {
        var future = executor.schedule(task, delayMs, TimeUnit.MILLISECONDS);
        run.getScheduledTasks().add(future);
    }

    private void emit(AgentEvent event) {
        try {
            listener.onEvent(event);
        } catch (Exception e) {
            log.warn("Error delivering agent event type={}", event.getType(), e);
        }
    }

    private AgentEvent.Builder buildBase(String type) {
        return AgentEvent.builder(type, run.getSessionId(), run.getTurnId(),
                run.getResponseId(), run.getAgentId(), run.getRunId());
    }
}
