'use client'
import { useState, useEffect } from 'react'
import { useMetricsStore } from '@/stores/metricsStore'

interface TraceSummary {
  traceId: string
  sessionId: string
  agentId: string
  status: string
  startTs: number
  endTs: number | null
}

const STATUS_STYLE: Record<string, { dot: string; text: string }> = {
  RUNNING:   { dot: 'bg-[var(--c-accent)] pulse-dot', text: 'text-[var(--c-accent)]' },
  COMPLETED: { dot: 'bg-[var(--c-green)]',            text: 'text-[var(--c-green)]' },
  CANCELED:  { dot: 'bg-[var(--c-orange)]',           text: 'text-[var(--c-orange)]' },
  TIMEOUT:   { dot: 'bg-[var(--c-red)]',              text: 'text-[var(--c-red)]' },
  ERROR:     { dot: 'bg-[var(--c-red)]',              text: 'text-[var(--c-red)]' },
}

interface TraceSearchPanelProps {
  onSelect: (traceId: string, sessionId: string) => void
  selectedId: string | null
}

export function TraceSearchPanel({ onSelect, selectedId }: TraceSearchPanelProps) {
  const { filters } = useMetricsStore()
  const [traces, setTraces] = useState<TraceSummary[]>([])
  const [loading, setLoading] = useState(false)
  const [sessionFilter, setSessionFilter] = useState('')

  const load = async (sid = sessionFilter) => {
    setLoading(true)
    try {
      const params = new URLSearchParams()
      if (sid)               params.set('sessionId', sid)
      if (filters.agentId)   params.set('agentId',   filters.agentId)
      if (filters.modelName) params.set('modelName', filters.modelName)
      if (filters.toolName)  params.set('toolName',  filters.toolName)
      const res = await fetch(`http://localhost:8080/api/traces?${params}`)
      const data = await res.json()
      setTraces(data.items ?? [])
    } catch {
      // ignore
    } finally {
      setLoading(false)
    }
  }

  useEffect(() => { load() }, [filters]) // eslint-disable-line react-hooks/exhaustive-deps

  return (
    <div className="bg-[var(--color-panel-surface)] border border-[var(--color-panel-border)] rounded-xl overflow-hidden">
      {/* Header */}
      <div className="flex items-center justify-between px-4 py-2.5 border-b border-[var(--color-panel-border)]">
        <span className="text-[11px] font-semibold text-[var(--c-text-panel)] tracking-wide">Trace 列表</span>
        <button
          onClick={() => load()}
          className="flex items-center gap-1 text-[10px] font-medium text-[var(--c-accent)] hover:opacity-80 transition-opacity"
        >
          <svg width="10" height="10" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2.5" strokeLinecap="round">
            <polyline points="23 4 23 10 17 10"/><path d="M20.49 15a9 9 0 1 1-2.12-9.36L23 10"/>
          </svg>
          刷新
        </button>
      </div>

      {/* Session filter */}
      <div className="px-4 py-2 border-b border-[var(--color-panel-border)] flex items-center gap-2">
        <svg width="10" height="10" viewBox="0 0 24 24" fill="none" stroke="var(--c-text-dim)" strokeWidth="2" strokeLinecap="round">
          <circle cx="11" cy="11" r="8"/><line x1="21" y1="21" x2="16.65" y2="16.65"/>
        </svg>
        <input
          type="text"
          placeholder="按 sessionId 过滤…"
          value={sessionFilter}
          onChange={(e) => setSessionFilter(e.target.value)}
          onKeyDown={(e) => { if (e.key === 'Enter') load(sessionFilter) }}
          className="flex-1 bg-transparent text-[10px] font-mono text-[var(--c-text-panel)] placeholder-[var(--c-text-dim)] outline-none"
        />
        {sessionFilter && (
          <button
            onClick={() => { setSessionFilter(''); load('') }}
            className="text-[var(--c-text-dim)] hover:text-[var(--c-text-panel)] transition-colors"
          >
            <svg width="10" height="10" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2.5">
              <line x1="18" y1="6" x2="6" y2="18"/><line x1="6" y1="6" x2="18" y2="18"/>
            </svg>
          </button>
        )}
      </div>

      {loading ? (
        <div className="p-6 text-center text-[11px] text-[var(--c-text-dim)]">加载中…</div>
      ) : traces.length === 0 ? (
        <div className="p-6 text-center text-[11px] text-[var(--c-text-dim)] italic">暂无 trace</div>
      ) : (
        <div className="max-h-64 overflow-y-auto scroll-dark divide-y divide-[var(--color-panel-border)]">
          {traces.map((t) => {
            const s = STATUS_STYLE[t.status] ?? { dot: 'bg-slate-500', text: 'text-[var(--c-text-dim)]' }
            const isSelected = selectedId === t.traceId
            return (
              <button
                key={t.traceId}
                onClick={() => onSelect(t.traceId, t.sessionId)}
                className={`w-full text-left px-4 py-2.5 transition-colors ${
                  isSelected
                    ? 'bg-[var(--color-panel-hover)]'
                    : 'hover:bg-[var(--color-panel-hover)]'
                }`}
              >
                <div className="flex items-center gap-2">
                  <span className={`w-1.5 h-1.5 rounded-full shrink-0 ${s.dot}`} />
                  <span className={`text-[10px] font-semibold font-mono ${s.text}`}>{t.status}</span>
                  <span className="text-[11px] font-mono text-[var(--c-text-panel)] truncate">
                    {t.traceId}
                  </span>
                </div>
                <div className="flex gap-3 mt-1 text-[10px] font-mono text-[var(--c-text-dim)] pl-3.5">
                  <span className="truncate max-w-24">{t.agentId}</span>
                  <span className="truncate max-w-28 text-[var(--c-purple)]">{t.sessionId}</span>
                  <span className="truncate">{new Date(t.startTs).toLocaleTimeString('zh')}</span>
                  {t.endTs && (
                    <span className="text-[var(--c-green)]">{t.endTs - t.startTs}ms</span>
                  )}
                </div>
              </button>
            )
          })}
        </div>
      )}
    </div>
  )
}
