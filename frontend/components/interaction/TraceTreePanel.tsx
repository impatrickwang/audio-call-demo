'use client'
import { useState } from 'react'
import { useTraceStore } from '@/stores/traceStore'
import { useSessionStore } from '@/stores/sessionStore'
import { SpanWaterfall } from '@/components/shared/SpanWaterfall'
import { EventTimeline } from '@/components/shared/EventTimeline'

const TURN_STATUS_COLOR: Record<string, string> = {
  COMPLETED: 'text-[var(--c-green)]',
  CANCELED:  'text-[var(--c-orange)]',
  RUNNING:   'text-[var(--c-accent)]',
  TIMEOUT:   'text-[var(--c-red)]',
}

export function TraceTreePanel() {
  const { spans, events } = useTraceStore()
  const { sessionId } = useSessionStore()
  const [selectedTraceId, setSelectedTraceId] = useState<string | null>(null)
  const [tab, setTab] = useState<'spans' | 'events'>('spans')

  if (!sessionId) {
    return (
      <div className="px-4 py-4 text-xs text-[var(--c-text-dim)]">
        请先创建会话
      </div>
    )
  }

  const sessionSpans = spans.filter((s) => s.attributes.sessionId === sessionId)
  const traceIds = [...new Set(sessionSpans.map((s) => s.traceId))].sort()

  if (traceIds.length === 0) {
    return (
      <div className="px-4 py-4 text-xs text-[var(--c-text-dim)] italic">
        等待 trace 数据…
      </div>
    )
  }

  const activeTraceId = selectedTraceId ?? traceIds[traceIds.length - 1]

  return (
    <div className="flex flex-col min-h-0">
      <p className="px-4 pt-4 pb-2.5 text-xs font-semibold tracking-widest uppercase text-[var(--c-text-dim)]">
        Trace
      </p>

      {/* Turn pills */}
      <div className="flex flex-wrap gap-1.5 px-4 pb-3">
        {traceIds.map((tid, i) => {
          const turnSpan = spans.find((s) => s.traceId === tid && s.name === 'turn')
          const isActive = tid === activeTraceId
          const colorCls = turnSpan ? TURN_STATUS_COLOR[turnSpan.status] ?? '' : ''
          return (
            <button
              key={tid}
              onClick={() => setSelectedTraceId(tid)}
              className={`text-xs font-mono px-2.5 py-1 rounded-md transition-all ${
                isActive
                  ? 'bg-[var(--c-accent)] text-white'
                  : 'bg-[var(--color-panel-surface)] text-[var(--c-text-dim)] hover:bg-[var(--color-panel-hover)]'
              }`}
            >
              T{i + 1}
              {turnSpan && !isActive && (
                <span className={`ml-1 ${colorCls}`}>●</span>
              )}
            </button>
          )
        })}
      </div>

      {/* Tab bar */}
      <div className="flex border-b border-[var(--color-panel-border)] px-4">
        {(['spans', 'events'] as const).map((t) => (
          <button
            key={t}
            onClick={() => setTab(t)}
            className={`text-xs font-semibold uppercase tracking-wider pb-2 mr-4 border-b-2 transition-colors ${
              tab === t
                ? 'border-[var(--c-accent)] text-[var(--c-accent)]'
                : 'border-transparent text-[var(--c-text-dim)] hover:text-[var(--c-text-panel)]'
            }`}
          >
            {t}
          </button>
        ))}
      </div>

      {/* Content */}
      <div className="flex-1 overflow-y-auto p-4 scroll-dark">
        {tab === 'spans' ? (
          <SpanWaterfall spans={spans} events={events} traceId={activeTraceId} />
        ) : (
          <EventTimeline events={events} spans={spans} traceId={activeTraceId} />
        )}
      </div>
    </div>
  )
}
