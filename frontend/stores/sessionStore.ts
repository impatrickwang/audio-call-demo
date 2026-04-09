'use client'
import { create } from 'zustand'
import { AgentId, FaultConfig, Message, ResponseStatus, SessionStatus } from '@/lib/types'

interface SessionStore {
  sessionId: string | null
  agentId: AgentId
  status: SessionStatus
  activeTurnId: string | null
  activeResponseId: string | null
  messages: Message[]
  streamingText: string
  streamingResponseId: string | null
  faultConfig: FaultConfig
  audioStreamActive: boolean
  speaking: boolean
  asrPartialText: string
  activeTurnIdForVoice: string | null
  ttsPlaying: boolean

  setSessionId: (id: string | null) => void
  setAgentId: (id: AgentId) => void
  setStatus: (s: SessionStatus) => void
  setActiveTurnId: (id: string | null) => void
  setActiveResponseId: (id: string | null) => void
  addUserMessage: (turnId: string, text: string) => void
  startAssistantMessage: (turnId: string, responseId: string) => void
  appendStreamingText: (responseId: string, delta: string) => void
  finalizeResponse: (responseId: string, status: ResponseStatus) => void
  setFaultConfig: (config: FaultConfig) => void
  setAudioStreamActive: (v: boolean) => void
  setSpeaking: (v: boolean) => void
  setAsrPartialText: (t: string) => void
  setActiveTurnIdForVoice: (id: string | null) => void
  updateVoiceTurnText: (turnId: string, text: string) => void
  setTtsPlaying: (v: boolean) => void
  reset: () => void
}

const defaultFaultConfig: FaultConfig = {
  extraFirstTokenDelayMs: 0,
  extraTokenIntervalMs: 0,
  extraToolDelayMs: 0,
  emitLateEventsAfterCancel: false,
  forceTimeout: false,
  audioChunkIntervalMs: 20,
  audioChunkStallEvery: 0,
  audioChunkStallDurationMs: 100,
  asrStreamingLagMs: 300,
  asrLatencyMs: 200,
  ttsEnabled: true,
  ttsFirstAudioLatencyMs: 300,
  ttsChunkIntervalMs: 200,
  ttsFramesPerChunk: 10,
  ttsChunkIntervalJitterMs: 0,
}

export const useSessionStore = create<SessionStore>((set, get) => ({
  sessionId: null,
  agentId: 'simple-chat',
  status: 'IDLE',
  activeTurnId: null,
  activeResponseId: null,
  messages: [],
  streamingText: '',
  streamingResponseId: null,
  faultConfig: defaultFaultConfig,
  audioStreamActive: false,
  speaking: false,
  asrPartialText: '',
  activeTurnIdForVoice: null,
  ttsPlaying: false,

  setSessionId: (id) => set({ sessionId: id }),
  setAgentId: (id) => set({ agentId: id }),
  setStatus: (s) => set({ status: s }),
  setActiveTurnId: (id) => set({ activeTurnId: id }),
  setActiveResponseId: (id) => set({ activeResponseId: id }),

  addUserMessage: (turnId, text) =>
    set((s) => ({
      messages: [...s.messages, { turnId, role: 'user', text }],
    })),

  startAssistantMessage: (turnId, responseId) =>
    set((s) => ({
      messages: [
        ...s.messages,
        { turnId, role: 'assistant', text: '', responseId, responseStatus: 'CREATED' },
      ],
      streamingText: '',
      streamingResponseId: responseId,
    })),

  appendStreamingText: (responseId, delta) =>
    set((s) => {
      if (s.streamingResponseId !== responseId) return {}
      const newText = s.streamingText + delta
      return {
        streamingText: newText,
        messages: s.messages.map((m) =>
          m.responseId === responseId ? { ...m, text: newText, responseStatus: 'STREAMING' as ResponseStatus } : m
        ),
      }
    }),

  finalizeResponse: (responseId, status) =>
    set((s) => ({
      streamingResponseId: s.streamingResponseId === responseId ? null : s.streamingResponseId,
      messages: s.messages.map((m) =>
        m.responseId === responseId ? { ...m, responseStatus: status } : m
      ),
    })),

  setFaultConfig: (config) => set({ faultConfig: config }),
  setAudioStreamActive: (v) => set({ audioStreamActive: v }),
  setSpeaking: (v) => set({ speaking: v }),
  setAsrPartialText: (t) => set({ asrPartialText: t }),
  setActiveTurnIdForVoice: (id) => set({ activeTurnIdForVoice: id }),
  setTtsPlaying: (v) => set({ ttsPlaying: v }),
  updateVoiceTurnText: (turnId, text) =>
    set((s) => ({
      messages: s.messages.map((m) =>
        m.turnId === turnId && m.role === 'user' ? { ...m, text } : m
      ),
    })),

  reset: () =>
    set({
      sessionId: null,
      status: 'IDLE',
      activeTurnId: null,
      activeResponseId: null,
      messages: [],
      streamingText: '',
      streamingResponseId: null,
      audioStreamActive: false,
      speaking: false,
      asrPartialText: '',
      activeTurnIdForVoice: null,
      ttsPlaying: false,
    }),
}))
