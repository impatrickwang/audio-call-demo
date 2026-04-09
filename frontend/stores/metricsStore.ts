'use client'
import { create } from 'zustand'
import { getFaultConfig, updateFaultConfig } from '@/lib/api'
import { FaultConfig, DEFAULT_AGENT_ID, AgentId } from '@/lib/types'

export interface MetricsOverview {
  window: { from: number; to: number }
  filters: { agentId: string; modelName: string; toolName: string }
  cards: {
    responseFirstTokenMsP50: number
    responseFirstTokenMsP95: number
    e2eFirstAudioMsP50: number
    e2eFirstAudioMsP95: number
    modelFirstTokenMsP50: number
    modelFirstTokenMsP95: number
    toolLatencyMsP50: number
    toolLatencyMsP95: number
    asrLatencyMsP50: number
    asrLatencyMsP95: number
    ttsFirstAudioLatencyMsP50: number
    ttsFirstAudioLatencyMsP95: number
    ttsInTimeRatioAvg: number
    audioUploadRealtimeRatioAvg: number
    modelTokenRateAvg: number
    responseTimeoutCount: number
    bargeInCount: number
    lateEventDroppedCount: number
  }
}

export interface MetricsSeries {
  name: string
  unit: string
  series: { ts: number; value: number; p50?: number; p95?: number }[]
}

export interface MetricFilters {
  // agentId is required — different agents have different models/tools, so
  // mixing their metrics would be misleading. Defaults to DEFAULT_AGENT_ID.
  agentId: AgentId
  modelName: string
  toolName: string
}

interface MetricsStore {
  overview: MetricsOverview | null
  series: MetricsSeries | null
  selectedMetric: string
  filters: MetricFilters
  faultConfig: FaultConfig
  loading: boolean

  fetchOverview: () => Promise<void>
  fetchSeries: (name: string) => Promise<void>
  fetchFaultConfig: () => Promise<void>
  saveFaultConfig: (config: FaultConfig) => Promise<void>
  setFilters: (f: Partial<MetricFilters>) => void
  setSelectedMetric: (name: string) => void
}

const BASE = 'http://localhost:8080'

async function apiFetch(url: string) {
  const res = await fetch(url)
  if (!res.ok) throw new Error(`${url} failed: ${res.status}`)
  return res.json()
}

export const useMetricsStore = create<MetricsStore>((set, get) => ({
  overview: null,
  series: null,
  selectedMetric: 'response_first_token_ms',
  filters: { agentId: DEFAULT_AGENT_ID, modelName: '', toolName: '' },
  faultConfig: { extraFirstTokenDelayMs: 0, extraTokenIntervalMs: 0, extraToolDelayMs: 0, emitLateEventsAfterCancel: false, forceTimeout: false, audioChunkIntervalMs: 20, audioChunkStallEvery: 0, audioChunkStallDurationMs: 100, asrStreamingLagMs: 300, asrLatencyMs: 200, ttsEnabled: true, ttsFirstAudioLatencyMs: 300, ttsChunkIntervalMs: 200, ttsFramesPerChunk: 10, ttsChunkIntervalJitterMs: 0 },
  loading: false,

  fetchOverview: async () => {
    const { filters } = get()
    const params = new URLSearchParams({ agentId: filters.agentId })
    if (filters.modelName) params.set('modelName', filters.modelName)
    if (filters.toolName) params.set('toolName', filters.toolName)
    const data = await apiFetch(`${BASE}/api/metrics/overview?${params}`)
    set({ overview: data })
  },

  fetchSeries: async (name: string) => {
    const { filters } = get()
    const params = new URLSearchParams({ name, agentId: filters.agentId })
    if (filters.modelName) params.set('modelName', filters.modelName)
    if (filters.toolName) params.set('toolName', filters.toolName)
    const data = await apiFetch(`${BASE}/api/metrics/series?${params}`)
    set({ series: data, selectedMetric: name })
  },

  fetchFaultConfig: async () => {
    const data = await getFaultConfig()
    set({ faultConfig: data })
  },

  saveFaultConfig: async (config: FaultConfig) => {
    const data = await updateFaultConfig(config)
    set({ faultConfig: data })
  },

  setFilters: (f) => set((s) => ({ filters: { ...s.filters, ...f } })),
  setSelectedMetric: (name) => set({ selectedMetric: name }),
}))
