'use client'
import { create } from 'zustand'

export interface Span {
  spanId: string
  parentSpanId: string | null
  traceId: string
  name: string
  status: string
  attributes: Record<string, string>
  startTs: number
  endTs: number | null
}

export interface TraceEvent {
  eventId: string
  traceId: string
  spanId: string | null
  name: string
  attributes: Record<string, string>
  ts: number
}

interface TraceStore {
  spans: Span[]
  events: TraceEvent[]
  upsertSpan: (span: Span) => void
  addEvent: (event: TraceEvent) => void
  clear: () => void
}

export const useTraceStore = create<TraceStore>((set) => ({
  spans: [],
  events: [],

  upsertSpan: (span) =>
    set((s) => {
      const filtered = s.spans.filter((x) => x.spanId !== span.spanId)
      return { spans: [...filtered, span] }
    }),

  addEvent: (event) =>
    set((s) => ({ events: [...s.events, event] })),

  clear: () => set({ spans: [], events: [] }),
}))
