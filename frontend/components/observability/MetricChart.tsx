'use client'
import { useMetricsStore } from '@/stores/metricsStore'
import {
  LineChart, Line, XAxis, YAxis, CartesianGrid, Tooltip, ResponsiveContainer, ReferenceLine, Legend,
} from 'recharts'

function formatTs(ts: number) {
  return new Date(ts).toLocaleTimeString('zh', { hour: '2-digit', minute: '2-digit', second: '2-digit' })
}

// eslint-disable-next-line @typescript-eslint/no-explicit-any
function CustomTooltip({ active, payload, label, unit }: any) {
  if (!active || !payload?.length) return null
  return (
    <div className="bg-[var(--color-panel-surface)] border border-[var(--color-panel-border2)] rounded-lg px-3 py-2 shadow-xl">
      <p className="text-[10px] text-[var(--c-text-dim)] font-mono mb-1">{label}</p>
      {payload.map((p: { name: string; value: number; color: string }) => (
        <p key={p.name} className="text-sm font-mono font-semibold" style={{ color: p.color }}>
          {p.name}: {p.value}
          <span className="text-[10px] text-[var(--c-text-dim)] ml-1">{unit}</span>
        </p>
      ))}
    </div>
  )
}

export function MetricChart() {
  const { series } = useMetricsStore()

  if (!series || series.series.length === 0) {
    return (
      <div className="flex flex-col items-center justify-center h-48 bg-[var(--color-panel-surface)] border border-[var(--color-panel-border)] rounded-xl gap-2">
        <svg width="24" height="24" viewBox="0 0 24 24" fill="none" stroke="var(--c-text-dim)" strokeWidth="1.5">
          <polyline points="22 12 18 12 15 21 9 3 6 12 2 12"/>
        </svg>
        <p className="text-xs text-[var(--c-text-dim)]">点击上方指标卡片查看时序</p>
      </div>
    )
  }

  const isLatency = series.name.endsWith('_ms')
  const isRatio = series.unit === 'ratio'
  const hasPercentiles = isLatency && series.series.some((p) => p.p50 != null)
  const displayUnit = isRatio ? '%' : series.unit

  const fmtVal = (v: number) => isRatio ? Number((v * 100).toFixed(1)) : Number(v.toFixed(2))

  const data = series.series.map((p) => ({
    ts: formatTs(p.ts),
    ...(hasPercentiles
      ? { p50: fmtVal(p.p50 ?? 0), p95: fmtVal(p.p95 ?? 0) }
      : { avg: fmtVal(p.value) }),
  }))

  const p50Values = hasPercentiles ? data.map((d) => (d as { p50: number }).p50) : data.map((d) => (d as { avg: number }).avg)
  const avg = p50Values.reduce((a, b) => a + b, 0) / p50Values.length

  return (
    <div className="bg-[var(--color-panel-surface)] border border-[var(--color-panel-border)] rounded-xl p-5">
      <div className="flex items-baseline gap-2 mb-4">
        <span className="text-sm font-semibold text-[var(--c-text-panel)]">{series.name}</span>
        <span className="text-[11px] font-mono text-[var(--c-text-dim)]">{displayUnit}</span>
      </div>
      <ResponsiveContainer width="100%" height={220}>
        <LineChart data={data} margin={{ top: 4, right: 4, bottom: 0, left: 0 }}>
          <CartesianGrid strokeDasharray="3 3" stroke="var(--color-panel-border)" vertical={false} />
          <XAxis
            dataKey="ts"
            tick={{ fontSize: 10, fill: 'var(--c-text-dim)', fontFamily: 'var(--font-mono)' }}
            axisLine={{ stroke: 'var(--color-panel-border)' }}
            tickLine={false}
          />
          <YAxis
            tick={{ fontSize: 10, fill: 'var(--c-text-dim)', fontFamily: 'var(--font-mono)' }}
            axisLine={false}
            tickLine={false}
            width={36}
          />
          <Tooltip content={<CustomTooltip unit={displayUnit} />} cursor={{ stroke: 'var(--color-panel-border2)', strokeWidth: 1 }} />
          {hasPercentiles && (
            <Legend
              wrapperStyle={{ fontSize: 10, color: 'var(--c-text-dim)', paddingTop: 8, fontFamily: 'var(--font-mono)' }}
            />
          )}
          <ReferenceLine
            y={avg}
            stroke="var(--c-text-dim)"
            strokeDasharray="4 4"
            strokeWidth={1}
          />
          {hasPercentiles ? (
            <>
              <Line
                type="monotone"
                dataKey="p50"
                name="P50"
                stroke="var(--c-accent)"
                strokeWidth={2}
                dot={{ r: 3, fill: 'var(--c-accent)', strokeWidth: 0 }}
                activeDot={{ r: 5, fill: 'var(--c-accent)', stroke: 'var(--color-panel-surface)', strokeWidth: 2 }}
              />
              <Line
                type="monotone"
                dataKey="p95"
                name="P95"
                stroke="var(--c-purple)"
                strokeWidth={2}
                strokeDasharray="5 3"
                dot={{ r: 3, fill: 'var(--c-purple)', strokeWidth: 0 }}
                activeDot={{ r: 5, fill: 'var(--c-purple)', stroke: 'var(--color-panel-surface)', strokeWidth: 2 }}
              />
            </>
          ) : (
            <Line
              type="monotone"
              dataKey="avg"
              name="avg"
              stroke="var(--c-accent)"
              strokeWidth={2}
              dot={{ r: 3, fill: 'var(--c-accent)', strokeWidth: 0 }}
              activeDot={{ r: 5, fill: 'var(--c-accent)', stroke: 'var(--color-panel-surface)', strokeWidth: 2 }}
            />
          )}
        </LineChart>
      </ResponsiveContainer>
    </div>
  )
}
