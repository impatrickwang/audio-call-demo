export type SessionStatus = 'IDLE' | 'OPENED' | 'CLOSED'
export type ResponseStatus = 'CREATED' | 'STREAMING' | 'CANCELING' | 'CANCELED' | 'COMPLETED' | 'TIMEOUT'

export interface Message {
  turnId: string
  role: 'user' | 'assistant'
  text: string
  responseId?: string
  responseStatus?: ResponseStatus
}

export interface WsMessage {
  type: string
  requestId?: string
  sessionId: string
  ts: number
  payload: Record<string, unknown>
}

export interface FaultConfig {
  extraFirstTokenDelayMs: number
  extraTokenIntervalMs: number
  extraToolDelayMs: number
  emitLateEventsAfterCancel: boolean
  forceTimeout: boolean
  audioChunkIntervalMs: number
  audioChunkStallEvery: number
  audioChunkStallDurationMs: number
  asrStreamingLagMs: number
  asrLatencyMs: number
  ttsEnabled: boolean
  ttsFirstAudioLatencyMs: number
  ttsChunkIntervalMs: number
  ttsFramesPerChunk: number
  ttsChunkIntervalJitterMs: number
}

export const AGENT_IDS = ['simple-chat', 'tool-chat'] as const
export type AgentId = typeof AGENT_IDS[number]

export const DEFAULT_AGENT_ID: AgentId = 'simple-chat'

// Static option lists for the observability filter bar. Kept hard-coded because
// the simulator only ships a small fixed set of models/tools — extend here when
// new ones are added to ScenarioEngine.
export const MODEL_NAMES = ['mock-gpt'] as const
export const TOOL_NAMES = ['get_stock_price'] as const
