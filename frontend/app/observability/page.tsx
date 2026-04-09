'use client'
import { useState, useEffect } from 'react'
import { useMetricsStore } from '@/stores/metricsStore'
import { MetricFilterBar } from '@/components/observability/MetricFilterBar'
import { MetricCards } from '@/components/observability/MetricCards'
import { MetricChart } from '@/components/observability/MetricChart'
import { TraceSearchPanel } from '@/components/observability/TraceSearchPanel'
import { TraceDetailPanel } from '@/components/observability/TraceDetailPanel'

export default function ObservabilityPage() {
  const { fetchOverview, fetchSeries } = useMetricsStore()
  const [selectedTrace, setSelectedTrace] = useState<{ traceId: string; sessionId: string } | null>(null)

  useEffect(() => {
    fetchOverview()
    fetchSeries('response_first_token_ms')
  }, []) // eslint-disable-line react-hooks/exhaustive-deps

  return (
    <div className="min-h-screen bg-[var(--color-panel)]">
      {/* ── Top bar ─────────────────────────────────────── */}
      <header className="sticky top-0 z-10 border-b border-[var(--color-panel-border)] bg-[var(--color-panel)]/95 backdrop-blur-sm">
        <div className="max-w-screen-xl mx-auto px-6 py-3 flex items-center gap-4">
          <a
            href="/"
            className="flex items-center gap-1.5 text-[11px] font-medium text-[var(--c-text-dim)] hover:text-[var(--c-text-panel)] transition-colors"
          >
            <svg width="12" height="12" viewBox="0 0 12 12" fill="none">
              <path d="M10 6H2M5 3L2 6l3 3" stroke="currentColor" strokeWidth="1.5" strokeLinecap="round" strokeLinejoin="round"/>
            </svg>
            返回对话
          </a>
          <div className="w-px h-4 bg-[var(--color-panel-border)]" />
          <h1 className="text-sm font-semibold text-[var(--c-text-panel)] tracking-tight">可观测性</h1>
          <span className="text-[10px] font-mono px-1.5 py-0.5 bg-[var(--color-panel-surface)] text-[var(--c-accent)] rounded border border-[var(--color-panel-border)] tracking-wider">
            METRICS · TRACES
          </span>
        </div>
      </header>

      <div className="max-w-screen-xl mx-auto px-6 py-6 space-y-6">
        {/* Filter + refresh */}
        <MetricFilterBar onApply={() => fetchOverview()} />

        {/* Metric cards */}
        <MetricCards onSelectMetric={(name) => fetchSeries(name)} />

        {/* Chart */}
        <MetricChart />

        {/* Trace section */}
        <div>
          <div className="flex items-center gap-2 mb-3">
            <span className="text-[10px] font-semibold tracking-widest uppercase text-[var(--c-text-dim)]">Traces</span>
            <div className="flex-1 h-px bg-[var(--color-panel-border)]" />
          </div>
          <div className="grid grid-cols-1 lg:grid-cols-2 gap-4">
            <TraceSearchPanel
              onSelect={(traceId, sessionId) => setSelectedTrace({ traceId, sessionId })}
              selectedId={selectedTrace?.traceId ?? null}
            />
            <TraceDetailPanel
              traceId={selectedTrace?.traceId ?? ''}
              sessionId={selectedTrace?.sessionId ?? ''}
            />
          </div>
        </div>
      </div>
    </div>
  )
}
