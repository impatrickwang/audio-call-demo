'use client'
import { useState, useEffect } from 'react'
import { Span, TraceEvent } from '@/stores/traceStore'
import { SpanWaterfall } from '@/components/shared/SpanWaterfall'
import { EventTimeline } from '@/components/shared/EventTimeline'

interface SessionInfo {
  sessionId: string
  agentId: string
  status: string
  startTs: number
}

interface TraceDetailPanelProps {
  traceId: string
  sessionId: string
}

export function TraceDetailPanel({ traceId, sessionId }: TraceDetailPanelProps) {
  const [spans, setSpans] = useState<Span[]>([])
  const [events, setEvents] = useState<TraceEvent[]>([])
  const [session, setSession] = useState<SessionInfo | null>(null)
  const [loading, setLoading] = useState(false)
  const [tab, setTab] = useState<'spans' | 'events'>('spans')

  useEffect(() => {
    if (!traceId || !sessionId) return
    setLoading(true)
    fetch(`http://localhost:8080/api/traces/sessions/${sessionId}`)
      .then((r) => r.json())
      .then((data) => {
        setSpans((data.spans ?? []).filter((s: Span) => s.traceId === traceId))
        setEvents((data.events ?? []).filter((e: TraceEvent) => e.traceId === traceId))
        setSession(data.session ?? null)
      })
      .catch(() => {})
      .finally(() => setLoading(false))
  }, [traceId, sessionId])

  if (!traceId) {
    return (
      <div className="flex flex-col items-center justify-center h-48 bg-[var(--color-panel-surface)] border border-[var(--color-panel-border)] rounded-xl gap-2">
        <svg width="24" height="24" viewBox="0 0 24 24" fill="none" stroke="var(--c-text-dim)" strokeWidth="1.5">
          <circle cx="11" cy="11" r="8"/><line x1="21" y1="21" x2="16.65" y2="16.65"/>
        </svg>
        <p className="text-xs text-[var(--c-text-dim)]">选择左侧 Trace 查看详情</p>
      </div>
    )
  }

  return (
    <div className="bg-[var(--color-panel-surface)] border border-[var(--color-panel-border)] rounded-xl overflow-hidden">
      {/* Header */}
      <div className="px-4 py-2.5 border-b border-[var(--color-panel-border)]">
        <span className="text-[11px] font-semibold text-[var(--c-text-panel)] tracking-wide block mb-2">Trace 详情</span>

        {/* Trace ID */}
        <div className="flex items-center gap-2 mb-1.5">
          <span className="text-[10px] text-[var(--c-text-dim)] w-14 shrink-0">trace</span>
          <span className="text-[10px] font-mono text-[var(--c-text-panel)] truncate">{traceId}</span>
        </div>

        {/* Session info */}
        {session && (
          <>
            <div className="flex items-center gap-2 mb-1">
              <span className="text-[10px] text-[var(--c-text-dim)] w-14 shrink-0">session</span>
              <span className="text-[10px] font-mono text-[var(--c-purple)] truncate">{session.sessionId}</span>
            </div>
            <div className="flex items-center gap-4">
              <div className="flex items-center gap-2">
                <span className="text-[10px] text-[var(--c-text-dim)] w-14 shrink-0">agent</span>
                <span className="text-[10px] font-mono text-[var(--c-accent)]">{session.agentId}</span>
              </div>
              <div className="flex items-center gap-2">
                <span className="text-[10px] text-[var(--c-text-dim)]">started</span>
                <span className="text-[10px] font-mono text-[var(--c-text-dim)]">
                  {new Date(session.startTs).toLocaleTimeString('zh')}
                </span>
              </div>
            </div>
          </>
        )}
      </div>

      {/* Tabs */}
      <div className="flex border-b border-[var(--color-panel-border)] px-4">
        {(['spans', 'events'] as const).map((t) => (
          <button
            key={t}
            onClick={() => setTab(t)}
            className={`text-[10px] font-semibold uppercase tracking-wider py-2 mr-4 border-b-2 transition-colors ${
              tab === t
                ? 'border-[var(--c-accent)] text-[var(--c-accent)]'
                : 'border-transparent text-[var(--c-text-dim)] hover:text-[var(--c-text-panel)]'
            }`}
          >
            {t} {t === 'spans' ? `(${spans.length})` : `(${events.length})`}
          </button>
        ))}
      </div>

      {/* Content */}
      <div className="p-4 max-h-96 overflow-y-auto scroll-dark">
        {loading ? (
          <p className="text-[11px] text-[var(--c-text-dim)] text-center py-4">加载中…</p>
        ) : tab === 'spans' ? (
          <SpanWaterfall spans={spans} events={events} traceId={traceId} />
        ) : (
          <EventTimeline events={events} spans={spans} traceId={traceId} />
        )}
      </div>
    </div>
  )
}
