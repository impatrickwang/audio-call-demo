'use client'
import { Span, TraceEvent } from '@/stores/traceStore'

interface SpanNodeProps {
  span: Span
  allSpans: Span[]
  events: TraceEvent[]
  depth: number
}

const STATUS_COLORS: Record<string, { dot: string; text: string }> = {
  RUNNING:   { dot: 'bg-[var(--c-accent)]',  text: 'text-[var(--c-accent)]' },
  COMPLETED: { dot: 'bg-[var(--c-green)]',   text: 'text-[var(--c-green)]' },
  CANCELED:  { dot: 'bg-[var(--c-orange)]',  text: 'text-[var(--c-orange)]' },
  TIMEOUT:   { dot: 'bg-[var(--c-red)]',     text: 'text-[var(--c-red)]' },
  ERROR:     { dot: 'bg-[var(--c-red)]',     text: 'text-[var(--c-red)]' },
}

function duration(span: Span): string {
  if (!span.endTs) return '···'
  const ms = span.endTs - span.startTs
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
  const spanId = span.spanId
  const ev = events.find((e) => e.name === 'asr_latency' && e.spanId === spanId)
  if (ev) return (ev.attributes.latencyMs as unknown) as number ?? null
  return null
}

function ttsFirstAudioLatency(span: Span, events: TraceEvent[]): number | null {
  if (span.name !== 'tts') return null
  const spanId = span.spanId
  const ev = events.find((e) => e.name === 'tts_first_audio_latency' && e.spanId === spanId)
  if (ev) return (ev.attributes.latencyMs as unknown) as number ?? null
  return null
}

function ttsChunkDelayCount(span: Span, events: TraceEvent[]): number {
  if (span.name !== 'tts') return 0
  const spanId = span.spanId
  return events.filter((e) => e.name === 'tts_chunk_delay' && e.spanId === spanId).length
}

function SpanNode({ span, allSpans, events, depth }: SpanNodeProps) {
  const children = allSpans.filter((s) => s.parentSpanId === span.spanId)
  const s = STATUS_COLORS[span.status] ?? { dot: 'bg-slate-400', text: 'text-slate-400' }
  const ftDelay = firstTokenDelay(span, events)
  const asrLatencyMs = asrLatency(span, events)
  const ttsFirstLatency = ttsFirstAudioLatency(span, events)
  const ttsDelays = ttsChunkDelayCount(span, events)
  const isBargeIn = span.name === 'tts' && span.attributes.barge_in === 'true'
  const hasChunkDelay = span.name === 'tts' && span.attributes.hasChunkDelay === 'true'

  return (
    <div>
      <div
        className="flex items-center gap-2 py-1.5 rounded hover:bg-[var(--color-panel-hover)] transition-colors"
        style={{ paddingLeft: `${depth * 14 + 6}px` }}
      >
        {depth > 0 && (
          <span className="text-[var(--color-panel-border2)] text-xs shrink-0">└</span>
        )}
        <span className={`w-1.5 h-1.5 rounded-full shrink-0 ${s.dot}`} />
        <span className="text-xs font-mono text-[var(--c-text-panel)] truncate">{span.name}</span>
        <span className={`text-xs font-mono shrink-0 ${s.text}`}>{duration(span)}</span>
        {ftDelay != null && (
          <span className="text-[10px] font-mono text-[var(--c-amber)] shrink-0" title="首 token 延迟">
            ⚡{ftDelay}ms
          </span>
        )}
        {asrLatencyMs != null && (
          <span className="text-[10px] font-mono text-[var(--c-green)] shrink-0" title="ASR 延迟 (vad_end→asr.final)">
            ⚡{asrLatencyMs}ms asr
          </span>
        )}
        {ttsFirstLatency != null && (
          <span className="text-[10px] font-mono text-blue-400 shrink-0" title="TTS 首帧音频延迟">
            ⚡{ttsFirstLatency}ms audio
          </span>
        )}
        {isBargeIn && (
          <span className="text-[10px] font-mono text-[var(--c-orange)] shrink-0" title="用户打断">
            ⚡barge-in
          </span>
        )}
        {hasChunkDelay && (
          <span className="text-[10px] font-mono text-yellow-400 shrink-0" title={`${ttsDelays} 次 chunk 延迟`}>
            ⚠{ttsDelays > 0 ? ttsDelays : ''} delay
          </span>
        )}
        {span.attributes.modelName && (
          <span className="text-xs text-[var(--c-purple)] font-mono shrink-0 truncate">
            {span.attributes.modelName}
          </span>
        )}
        {span.attributes.toolName && (
          <span className="text-xs text-[var(--c-amber)] font-mono shrink-0 truncate">
            {span.attributes.toolName}
          </span>
        )}
      </div>
      {children.map((child) => (
        <SpanNode key={child.spanId} span={child} allSpans={allSpans} events={events} depth={depth + 1} />
      ))}
    </div>
  )
}

interface SpanTreeProps {
  spans: Span[]
  events: TraceEvent[]
  traceId: string
}

export function SpanTree({ spans, events, traceId }: SpanTreeProps) {
  const traceSpans = spans.filter((s) => s.traceId === traceId)
  const roots = traceSpans.filter((s) => !s.parentSpanId)

  if (roots.length === 0) {
    return <div className="text-xs text-[var(--c-text-dim)] italic">暂无 span</div>
  }

  return (
    <div className="space-y-px">
      {roots.map((root) => (
        <SpanNode key={root.spanId} span={root} allSpans={traceSpans} events={events} depth={0} />
      ))}
    </div>
  )
}
