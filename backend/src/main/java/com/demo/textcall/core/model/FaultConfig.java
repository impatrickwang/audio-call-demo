package com.demo.textcall.core.model;

public class FaultConfig {
    private long extraFirstTokenDelayMs = 0;
    private long extraTokenIntervalMs = 0;
    private long extraToolDelayMs = 0;
    private boolean emitLateEventsAfterCancel = false;
    private boolean forceTimeout = false;
    // Audio upload simulation (frontend uses these)
    private int audioChunkIntervalMs = 20;
    private int audioChunkStallEvery = 0;
    private int audioChunkStallDurationMs = 100;
    // ASR delay injection (backend AsrProcessor uses these)
    private long asrStreamingLagMs = 300;
    private long asrLatencyMs = 200;
    // TTS output simulation (backend TtsProcessor uses these)
    private boolean ttsEnabled = true;
    private long ttsFirstAudioLatencyMs = 300;
    private long ttsChunkIntervalMs = 200;
    private int ttsChunkDelayThresholdMs = 50;
    private int ttsFramesPerChunk = 10;           // 1–20, each frame = 20ms audio
    private long ttsChunkIntervalJitterMs = 0;    // 0–500ms, ± random on interval

    public FaultConfig() {}

    public FaultConfig(long extraFirstTokenDelayMs, long extraTokenIntervalMs, long extraToolDelayMs,
                       boolean emitLateEventsAfterCancel, boolean forceTimeout) {
        this.extraFirstTokenDelayMs = extraFirstTokenDelayMs;
        this.extraTokenIntervalMs = extraTokenIntervalMs;
        this.extraToolDelayMs = extraToolDelayMs;
        this.emitLateEventsAfterCancel = emitLateEventsAfterCancel;
        this.forceTimeout = forceTimeout;
    }

    public long getExtraFirstTokenDelayMs() { return extraFirstTokenDelayMs; }
    public void setExtraFirstTokenDelayMs(long v) { this.extraFirstTokenDelayMs = v; }
    public long getExtraTokenIntervalMs() { return extraTokenIntervalMs; }
    public void setExtraTokenIntervalMs(long v) { this.extraTokenIntervalMs = v; }
    public long getExtraToolDelayMs() { return extraToolDelayMs; }
    public void setExtraToolDelayMs(long v) { this.extraToolDelayMs = v; }
    public boolean isEmitLateEventsAfterCancel() { return emitLateEventsAfterCancel; }
    public void setEmitLateEventsAfterCancel(boolean v) { this.emitLateEventsAfterCancel = v; }
    public boolean isForceTimeout() { return forceTimeout; }
    public void setForceTimeout(boolean v) { this.forceTimeout = v; }
    public int getAudioChunkIntervalMs() { return audioChunkIntervalMs; }
    public void setAudioChunkIntervalMs(int v) { this.audioChunkIntervalMs = v; }
    public int getAudioChunkStallEvery() { return audioChunkStallEvery; }
    public void setAudioChunkStallEvery(int v) { this.audioChunkStallEvery = v; }
    public int getAudioChunkStallDurationMs() { return audioChunkStallDurationMs; }
    public void setAudioChunkStallDurationMs(int v) { this.audioChunkStallDurationMs = v; }
    public long getAsrStreamingLagMs() { return asrStreamingLagMs; }
    public void setAsrStreamingLagMs(long v) { this.asrStreamingLagMs = v; }
    public long getAsrLatencyMs() { return asrLatencyMs; }
    public void setAsrLatencyMs(long v) { this.asrLatencyMs = v; }
    public boolean isTtsEnabled() { return ttsEnabled; }
    public void setTtsEnabled(boolean v) { this.ttsEnabled = v; }
    public long getTtsFirstAudioLatencyMs() { return ttsFirstAudioLatencyMs; }
    public void setTtsFirstAudioLatencyMs(long v) { this.ttsFirstAudioLatencyMs = v; }
    public long getTtsChunkIntervalMs() { return ttsChunkIntervalMs; }
    public void setTtsChunkIntervalMs(long v) { this.ttsChunkIntervalMs = v; }
    public int getTtsChunkDelayThresholdMs() { return ttsChunkDelayThresholdMs; }
    public void setTtsChunkDelayThresholdMs(int v) { this.ttsChunkDelayThresholdMs = v; }
    public int getTtsFramesPerChunk() { return ttsFramesPerChunk; }
    public void setTtsFramesPerChunk(int v) { this.ttsFramesPerChunk = v; }
    public long getTtsChunkIntervalJitterMs() { return ttsChunkIntervalJitterMs; }
    public void setTtsChunkIntervalJitterMs(long v) { this.ttsChunkIntervalJitterMs = v; }
}
