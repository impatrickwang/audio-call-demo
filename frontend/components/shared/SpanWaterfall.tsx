'use client'
import { useEffect, useRef, useState } from 'react'
import { Span, TraceEvent } from '@/stores/traceStore'

// ── helpers (same logic as SpanTree) ────────────────────────────────────────

function duration(span: Span, now: number): string {
  const end = span.endTs ?? now
  const ms = end - span.startTs
  return ms >= 1000 ? `${(ms / 1000).toFixed(2)}s` : `${ms}ms`
}

function firstTokenDelay(span: Span, events: TraceEvent[]): number | null {
  if (span.name === 'model') {
    const modelCallId = span.attributes.modelCallId
    if (!modelCallId) return null
    const ev = events.find((e) => e.name === 'model.first_token' && e.attributes.modelCallId === modelCallId)
    if (ev) return ev.ts - span.startTs
  }
  if (span.name === 'agent' || span.name === 'response') {
    const responseId = span.attributes.responseId
    if (!responseId) return null
    const ev = events.find((e) => e.name === 'agent.first_token' && e.attributes.responseId === responseId)
    if (ev) return ev.ts - span.startTs
  }
  return null
}

function asrLatency(span: Span, events: TraceEvent[]): number | null {
  if (span.name !== 'request') return null
  const ev = events.find((e) => e.name === 'asr_latency' && e.spanId === span.spanId)
  if (ev) return (ev.attributes.latencyMs as unknown) as number ?? null
  return null
}

function ttsFirstAudioLatency(span: Span, events: TraceEvent[]): number | null {
  if (span.name !== 'tts') return null
  const ev = events.find((e) => e.name === 'tts_first_audio_latency' && e.spanId === span.spanId)
  if (ev) return (ev.attributes.latencyMs as unknown) as number ?? null
  return null
}

function ttsChunkDelayCount(span: Span, events: TraceEvent[]): number {
  if (span.name !== 'tts') return 0
  return events.filter((e) => e.name === 'tts_chunk_delay' && e.spanId === span.spanId).length
}

// ── colors ───────────────────────────────────────────────────────────────────

const SPAN_COLORS: Record<string, { bg: string; text: string }> = {
  turn:     { bg: '#f472b6', text: '#fff' },
  response: { bg: '#a78bfa', text: '#fff' },
  agent:    { bg: '#60a5fa', text: '#fff' },
  model:    { bg: '#4ade80', text: '#111' },
  tts:      { bg: '#fb923c', text: '#fff' },
  request:  { bg: '#2dd4bf', text: '#111' },
}
const DEFAULT_COLOR = { bg: '#94a3b8', text: '#111' }
const ERROR_COLOR   = { bg: '#f85149', text: '#fff' }

function spanColor(span: Span) {
  if (span.status === 'ERROR' || span.status === 'TIMEOUT') return ERROR_COLOR
  return SPAN_COLORS[span.name] ?? DEFAULT_COLOR
}

// ── flatten tree (DFS) ───────────────────────────────────────────────────────

interface FlatSpan { span: Span; depth: number }

// Spans that should be promoted to their parent's depth level
const SAME_LEVEL_AS_PARENT = new Set(['response', 'request'])

function flatten(span: Span, allSpans: Span[], depth: number, out: FlatSpan[], parentName?: string) {
  // If this span should be at same level as its sibling (e.g. response alongside request)
  const visualDepth =
    SAME_LEVEL_AS_PARENT.has(span.name) && parentName && SAME_LEVEL_AS_PARENT.has(parentName)
      ? depth - 1
      : depth
  out.push({ span, depth: Math.max(0, visualDepth) })
  const children = allSpans.filter((s) => s.parentSpanId === span.spanId)
  for (const child of children) flatten(child, allSpans, visualDepth + 1, out, span.name)
}

// Collect all descendant spans (inclusive of the span itself)
function allDescendants(spanId: string, allSpans: Span[]): Span[] {
  const out: Span[] = []
  const queue = [spanId]
  while (queue.length) {
    const id = queue.pop()!
    const children = allSpans.filter((s) => s.parentSpanId === id)
    for (const c of children) {
      out.push(c)
      queue.push(c.spanId)
    }
  }
  return out
}

// Effective end time:
//   response → extend to cover tts descendants
//   turn     → extend to cover all descendants (i.e. until everything finishes)
function effectiveEndTs(span: Span, allSpans: Span[], now: number): number {
  if (span.name === 'response') {
    const descs = allDescendants(span.spanId, allSpans)
    const ttsEnds = descs.filter((s) => s.name === 'tts').map((s) => s.endTs ?? now)
    return Math.max(span.endTs ?? now, ...ttsEnds)
  }
  if (span.name === 'turn') {
    const descs = allDescendants(span.spanId, allSpans)
    const allEnds = descs.map((s) => s.endTs ?? now)
    return Math.max(span.endTs ?? now, ...allEnds)
  }
  return span.endTs ?? now
}

// ── event marker colours ─────────────────────────────────────────────────────

const EVENT_COLORS: Record<string, string> = {
  'agent.first_token':  '#3fb950',
  'model.first_token':  '#58a6ff',
  'cancel_requested':   '#e3b341',
  'cancel_previous':    '#d29922',
  'late_event_dropped': '#f85149',
  'asr_latency':        '#2dd4bf',
  'tts_first_audio_latency': '#a78bfa',
}

// ── tooltip ───────────────────────────────────────────────────────────────────

interface TooltipData {
  span: Span
  x: number
  y: number
}

function Tooltip({ span, events, now }: { span: Span; events: TraceEvent[]; now: number }) {
  const ftDelay = firstTokenDelay(span, events)
  const asrMs = asrLatency(span, events)
  const ttsFirst = ttsFirstAudioLatency(span, events)
  const ttsDelays = ttsChunkDelayCount(span, events)
  const isBargeIn = span.name === 'tts' && span.attributes.barge_in === 'true'
  const hasChunkDelay = span.name === 'tts' && span.attributes.hasChunkDelay === 'true'

  const rows: { label: string; value: string }[] = [
    { label: 'span', value: span.name },
    { label: 'status', value: span.status },
    { label: 'duration', value: duration(span, now) },
  ]
  if (ftDelay != null)   rows.push({ label: 'first token', value: `${ftDelay}ms` })
  if (asrMs != null)     rows.push({ label: 'asr latency', value: `${asrMs}ms` })
  if (ttsFirst != null)  rows.push({ label: 'tts first audio', value: `${ttsFirst}ms` })
  if (isBargeIn)         rows.push({ label: 'barge-in', value: 'yes' })
  if (hasChunkDelay)     rows.push({ label: 'chunk delays', value: String(ttsDelays) })
  if (span.attributes.modelName) rows.push({ label: 'model', value: span.attributes.modelName })
  if (span.attributes.toolName)  rows.push({ label: 'tool', value: span.attributes.toolName })

  return (
    <div className="space-y-0.5">
      {rows.map((r) => (
        <div key={r.label} className="flex gap-2">
          <span className="text-[var(--c-text-dim)] w-24 shrink-0">{r.label}</span>
          <span className="text-[var(--c-text-panel)] font-mono">{r.value}</span>
        </div>
      ))}
    </div>
  )
}

// ── main component ─────────────────────────────────────────────────────────

interface SpanWaterfallProps {
  spans: Span[]
  events: TraceEvent[]
  traceId: string
}

const TICK_COUNT = 5

export function SpanWaterfall({ spans, events, traceId }: SpanWaterfallProps) {
  const [now, setNow] = useState(() => Date.now())
  const [tooltip, setTooltip] = useState<TooltipData | null>(null)
  const containerRef = useRef<HTMLDivElement>(null)

  const traceSpans = spans.filter((s) => s.traceId === traceId)
  const hasRunning = traceSpans.some((s) => !s.endTs)

  useEffect(() => {
    if (!hasRunning) return
    const id = setInterval(() => setNow(Date.now()), 80)
    return () => clearInterval(id)
  }, [hasRunning])

  if (traceSpans.length === 0) {
    return <div className="text-xs text-[var(--c-text-dim)] italic">暂无 span</div>
  }

  const roots = traceSpans.filter((s) => !s.parentSpanId)
  const flat: FlatSpan[] = []
  for (const root of roots) flatten(root, traceSpans, 0, flat, undefined)

  const minTs = Math.min(...traceSpans.map((s) => s.startTs))
  const maxTs = Math.max(...traceSpans.map((s) => s.endTs ?? now))
  const range = Math.max(maxTs - minTs, 1)

  const toLeft  = (ts: number) => ((ts - minTs) / range) * 100
  const toWidth = (start: number, end: number | null) => (((end ?? now) - start) / range) * 100

  // time-axis ticks
  const ticks = Array.from({ length: TICK_COUNT + 1 }, (_, i) => ({
    pct: (i / TICK_COUNT) * 100,
    ms: Math.round((range * i) / TICK_COUNT),
  }))

  // events for this trace
  const traceEvents = events.filter((e) => {
    const s = traceSpans.find((sp) => sp.spanId === e.spanId)
    return s != null
  })

  return (
    <div ref={containerRef} className="text-xs select-none" style={{ position: 'relative' }}>
      {/* header row */}
      <div className="flex items-stretch mb-1" style={{ minHeight: 20 }}>
        {/* label col */}
        <div style={{ width: '38%', flexShrink: 0 }} />
        {/* timeline col */}
        <div className="relative flex-1" style={{ height: 20 }}>
          {ticks.map((t) => (
            <div
              key={t.pct}
              className="absolute top-0 flex flex-col items-center"
              style={{ left: `${t.pct}%`, transform: 'translateX(-50%)' }}
            >
              <span className="text-[10px] text-[var(--c-text-dim)] whitespace-nowrap">
                {t.ms >= 1000 ? `${(t.ms / 1000).toFixed(1)}s` : `${t.ms}ms`}
              </span>
            </div>
          ))}
          {/* right arrow label */}
          <span
            className="absolute right-0 top-0 text-[10px] italic text-[var(--c-text-dim)]"
            style={{ transform: 'translateY(-1px)' }}
          >
            time →
          </span>
        </div>
      </div>

      {/* span rows */}
      {flat.map(({ span, depth }) => {
        const color = spanColor(span)
        const effEnd   = effectiveEndTs(span, traceSpans, now)
        const barLeft  = toLeft(span.startTs)
        const barWidth = toWidth(span.startTs, effEnd === now ? null : effEnd)
        const isRunning = !span.endTs
        const dur = duration(span, now)

        // Only show a curated set of important event markers on each bar
        const MARKER_WHITELIST = new Set([
          'agent.first_token', 'model.first_token', 'cancel_requested', 'cancel_previous',
        ])
        const spanEvents = traceEvents.filter(
          (e) => e.spanId === span.spanId && MARKER_WHITELIST.has(e.name)
        )

        return (
          <div
            key={span.spanId}
            className="flex items-center hover:bg-[var(--color-panel-hover)] transition-colors rounded"
            style={{ minHeight: 26 }}
            onMouseEnter={(ev) => {
              const rect = containerRef.current?.getBoundingClientRect()
              if (rect) setTooltip({ span, x: ev.clientX - rect.left, y: ev.clientY - rect.top })
            }}
            onMouseMove={(ev) => {
              const rect = containerRef.current?.getBoundingClientRect()
              if (rect) setTooltip((t) => t ? { ...t, x: ev.clientX - rect.left, y: ev.clientY - rect.top } : t)
            }}
            onMouseLeave={() => setTooltip(null)}
          >
            {/* label */}
            <div
              className="flex items-center gap-1 font-mono text-[var(--c-text-panel)] truncate shrink-0"
              style={{ width: '38%', paddingLeft: `${depth * 12 + 4}px`, paddingRight: 6 }}
            >
              {depth > 0 && <span className="text-[var(--color-panel-border2)] shrink-0">└</span>}
              <span
                className="w-1.5 h-1.5 rounded-full shrink-0"
                style={{ background: color.bg }}
              />
              <span className="truncate text-[11px]">{span.name}</span>
              <span className="text-[10px] text-[var(--c-text-dim)] shrink-0 ml-auto">{dur}</span>
            </div>

            {/* timeline */}
            <div className="relative flex-1" style={{ height: 22 }}>
              {/* grid lines */}
              {ticks.slice(1, -1).map((t) => (
                <div
                  key={t.pct}
                  className="absolute top-0 bottom-0"
                  style={{
                    left: `${t.pct}%`,
                    width: 1,
                    background: 'var(--color-panel-border)',
                    opacity: 0.5,
                  }}
                />
              ))}

              {/* bar */}
              <div
                className="absolute top-1/2 rounded"
                style={{
                  left: `${barLeft}%`,
                  width: `${Math.max(barWidth, 0.5)}%`,
                  height: 14,
                  transform: 'translateY(-50%)',
                  background: color.bg,
                  opacity: isRunning ? 0.85 : 1,
                  transition: isRunning ? 'width 80ms linear' : undefined,
                  overflow: 'hidden',
                  minWidth: 2,
                }}
              >
                {/* pulsing right edge for running spans */}
                {isRunning && (
                  <div
                    className="absolute right-0 top-0 bottom-0"
                    style={{
                      width: 4,
                      background: 'rgba(255,255,255,0.6)',
                      animation: 'pulse-dot 1s ease-in-out infinite',
                    }}
                  />
                )}
                {/* inline label if bar is wide enough */}
                {barWidth > 12 && (
                  <span
                    className="absolute inset-0 flex items-center justify-center text-[9px] font-mono font-semibold pointer-events-none px-1 truncate"
                    style={{ color: color.text }}
                  >
                    {span.name}
                  </span>
                )}
              </div>

              {/* event markers */}
              {spanEvents.map((ev) => {
                const evLeft = toLeft(ev.ts)
                const evColor = EVENT_COLORS[ev.name] ?? '#ffffff'
                return (
                  <div
                    key={ev.eventId}
                    className="absolute top-0 bottom-0"
                    style={{
                      left: `${evLeft}%`,
                      width: 1.5,
                      background: evColor,
                      opacity: 0.9,
                      zIndex: 2,
                    }}
                    title={ev.name}
                  />
                )
              })}
            </div>
          </div>
        )
      })}

      {/* floating tooltip — flips above cursor when near bottom of container */}
      {tooltip && (() => {
        const containerH = containerRef.current?.offsetHeight ?? 9999
        const TOOLTIP_H = 160  // rough estimate
        const flipUp = tooltip.y + TOOLTIP_H + 16 > containerH
        return (
          <div
            className="absolute z-50 pointer-events-none rounded-md border border-[var(--color-panel-border)] bg-[var(--color-panel)] px-3 py-2 text-[11px] shadow-xl"
            style={{
              left: Math.min(tooltip.x + 12, (containerRef.current?.offsetWidth ?? 9999) - 272),
              ...(flipUp
                ? { bottom: containerH - tooltip.y + 8 }
                : { top: tooltip.y + 8 }),
              maxWidth: 260,
              backdropFilter: 'blur(4px)',
            }}
          >
            <Tooltip span={tooltip.span} events={events} now={now} />
          </div>
        )
      })()}
    </div>
  )
}
