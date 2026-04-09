package com.demo.textcall.core.model;

import com.demo.textcall.core.AsrProcessor;
import com.demo.textcall.core.AudioDeliveryTracker;
import com.demo.textcall.core.TtsProcessor;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.ReentrantLock;

public class SessionState {
    private final String sessionId;
    private final String agentId;
    private volatile SessionStatus status;
    private volatile String activeTurnId;
    private volatile String activeResponseId;
    private final Map<String, TurnState> turns = new LinkedHashMap<>();
    private final Map<String, ResponseState> responses = new LinkedHashMap<>();
    private final Map<String, RequestState> requests = new LinkedHashMap<>();
    private final ReentrantLock lock = new ReentrantLock();
    private final long createdAt;
    private volatile AsrProcessor asrProcessor;
    private volatile AudioDeliveryTracker audioDeliveryTracker;
    private volatile TtsProcessor ttsProcessor;
    // Circular VAD audio buffer: stores raw 960B PCM frames captured during VAD (max 1500 = 30s)
    private final List<byte[]> vadAudioBuffer = Collections.synchronizedList(new ArrayList<>());
    private static final int VAD_BUFFER_MAX_FRAMES = 1500;

    public SessionState(String sessionId, String agentId) {
        this.sessionId = sessionId;
        this.agentId = agentId;
        this.status = SessionStatus.OPENED;
        this.createdAt = System.currentTimeMillis();
    }

    public void lock() { lock.lock(); }
    public void unlock() { lock.unlock(); }

    public String getSessionId() { return sessionId; }
    public String getAgentId() { return agentId; }
    public SessionStatus getStatus() { return status; }
    public void setStatus(SessionStatus status) { this.status = status; }
    public String getActiveTurnId() { return activeTurnId; }
    public void setActiveTurnId(String activeTurnId) { this.activeTurnId = activeTurnId; }
    public String getActiveResponseId() { return activeResponseId; }
    public void setActiveResponseId(String activeResponseId) { this.activeResponseId = activeResponseId; }
    public Map<String, TurnState> getTurns() { return turns; }
    public Map<String, ResponseState> getResponses() { return responses; }
    public Map<String, RequestState> getRequests() { return requests; }
    public long getCreatedAt() { return createdAt; }
    public AsrProcessor getAsrProcessor() { return asrProcessor; }
    public void setAsrProcessor(AsrProcessor asrProcessor) { this.asrProcessor = asrProcessor; }
    public AudioDeliveryTracker getAudioDeliveryTracker() { return audioDeliveryTracker; }
    public void setAudioDeliveryTracker(AudioDeliveryTracker tracker) { this.audioDeliveryTracker = tracker; }
    public TtsProcessor getTtsProcessor() { return ttsProcessor; }
    public void setTtsProcessor(TtsProcessor ttsProcessor) { this.ttsProcessor = ttsProcessor; }
    public List<byte[]> getVadAudioBuffer() { return vadAudioBuffer; }
    public void bufferVadAudio(byte[] pcm) {
        synchronized (vadAudioBuffer) {
            if (vadAudioBuffer.size() >= VAD_BUFFER_MAX_FRAMES) {
                vadAudioBuffer.remove(0);
            }
            vadAudioBuffer.add(pcm);
        }
    }
}
