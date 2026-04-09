'use client'
import { TraceEvent, Span } from '@/stores/traceStore'

interface EventTimelineProps {
  events: TraceEvent[]
  spans: Span[]
  traceId: string
}

const EVENT_STYLE: Record<string, { dot: string; text: string }> = {
  'agent.first_token':   { dot: 'bg-[var(--c-green)]',   text: 'text-[var(--c-green)]' },
  'model.first_token':   { dot: 'bg-[var(--c-accent)]',  text: 'text-[var(--c-accent)]' },
  'cancel_requested':    { dot: 'bg-[var(--c-orange)]',  text: 'text-[var(--c-orange)]' },
  'cancel_previous':     { dot: 'bg-[var(--c-amber)]',   text: 'text-[var(--c-amber)]' },
  'late_event_dropped':  { dot: 'bg-[var(--c-red)]',     text: 'text-[var(--c-red)]' },
}

function fmtDelta(ms: number): string {
  if (ms === 0) return '+0'
  return ms >= 1000 ? `+${(ms / 1000).toFixed(2)}s` : `+${ms}ms`
}

export function EventTimeline({ events, spans, traceId }: EventTimelineProps) {
  const traceEvents = events
    .filter((e) => e.traceId === traceId)
    .sort((a, b) => a.ts - b.ts)

  if (traceEvents.length === 0) {
    return <div className="text-xs text-[var(--c-text-dim)] italic">暂无事件</div>
  }

  const traceSpans = spans.filter((s) => s.traceId === traceId)
  // Use the turn span (root) startTs as the common reference point — same as span durations
  const rootSpan = traceSpans.find((s) => s.name === 'turn') ?? traceSpans[0]
  const baseTs = rootSpan?.startTs ?? traceEvents[0].ts

  const spanById = new Map(traceSpans.map((s) => [s.spanId, s]))

  return (
    <div className="relative">
      <div className="absolute left-[5px] top-2 bottom-2 w-px bg-[var(--color-panel-border)]" />
      <div className="space-y-3 pl-5">
        {traceEvents.map((e) => {
          const s = EVENT_STYLE[e.name] ?? { dot: 'bg-[var(--c-text-dim)]', text: 'text-[var(--c-text-dim)]' }
          const parentSpan = e.spanId ? spanById.get(e.spanId) : null
          return (
            <div key={e.eventId} className="relative flex items-start gap-2">
              <span className={`absolute -left-[15px] top-1.5 w-2 h-2 rounded-full shrink-0 ${s.dot}`} />
              <div className="flex flex-col gap-0.5 min-w-0">
                <div className="flex items-baseline gap-1.5">
                  <span className={`text-xs font-mono font-medium ${s.text}`}>{e.name}</span>
                  {parentSpan && (
                    <span className="text-[10px] font-mono text-[var(--c-text-dim)] truncate">
                      @ {parentSpan.name}
                    </span>
                  )}
                </div>
                <span className="text-[10px] font-mono text-[var(--c-text-dim)]">
                  {fmtDelta(e.ts - baseTs)}
                  <span className="ml-1 opacity-50">from turn start</span>
                </span>
              </div>
            </div>
          )
        })}
      </div>
    </div>
  )
}
