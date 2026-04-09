'use client'
import { useMetricsStore } from '@/stores/metricsStore'

// Paired card: P50 + P95 in one box
interface PairedCardDef {
  kind: 'paired'
  label: string
  metricName: string
  accent: string
  keyP50: string
  keyP95: string
  unit: string
}

// Single-value card
interface SingleCardDef {
  kind: 'single'
  label: string
  metricName: string
  accent: string
  key: string
  unit: string
}

type CardDef = PairedCardDef | SingleCardDef

const CARDS: CardDef[] = [
  {
    kind: 'paired', label: '端到端延迟', metricName: 'e2e_first_audio_ms',
    accent: 'var(--c-accent)', unit: 'ms',
    keyP50: 'e2eFirstAudioMsP50', keyP95: 'e2eFirstAudioMsP95',
  },
  {
    kind: 'paired', label: '模型首Token', metricName: 'model_first_token_ms',
    accent: 'var(--c-purple)', unit: 'ms',
    keyP50: 'modelFirstTokenMsP50', keyP95: 'modelFirstTokenMsP95',
  },
  {
    kind: 'paired', label: '工具延迟', metricName: 'tool_latency_ms',
    accent: 'var(--c-amber)', unit: 'ms',
    keyP50: 'toolLatencyMsP50', keyP95: 'toolLatencyMsP95',
  },
  {
    kind: 'paired', label: 'ASR 延迟', metricName: 'asr_latency_ms',
    accent: 'var(--c-green)', unit: 'ms',
    keyP50: 'asrLatencyMsP50', keyP95: 'asrLatencyMsP95',
  },
  {
    kind: 'paired', label: 'TTS 首帧', metricName: 'tts_first_audio_latency_ms',
    accent: 'var(--c-accent)', unit: 'ms',
    keyP50: 'ttsFirstAudioLatencyMsP50', keyP95: 'ttsFirstAudioLatencyMsP95',
  },
  {
    kind: 'single', label: 'TTS 准时率', metricName: 'tts_in_time_ratio',
    accent: 'var(--c-green)', unit: '%', key: 'ttsInTimeRatioAvg',
  },
  {
    kind: 'single', label: '上行实时率', metricName: 'audio_upload_realtime_ratio',
    accent: 'var(--c-green)', unit: '%', key: 'audioUploadRealtimeRatioAvg',
  },
  {
    kind: 'single', label: '模型 速率', metricName: 'model_token_rate',
    accent: 'var(--c-green)', unit: 't/s', key: 'modelTokenRateAvg',
  },
  {
    kind: 'single', label: '打断次数', metricName: 'barge_in_count',
    accent: 'var(--c-orange)', unit: '', key: 'bargeInCount',
  },
  {
    kind: 'single', label: '超时次数', metricName: 'response_timeout_count',
    accent: 'var(--c-red)', unit: '', key: 'responseTimeoutCount',
  },
  {
    kind: 'single', label: '晚到事件', metricName: 'late_event_dropped_count',
    accent: 'var(--c-red)', unit: '', key: 'lateEventDroppedCount',
  },
]

function fmt(value: number | null | undefined, unit: string) {
  if (value == null) return null
  if (unit === '%') return (Number(value) * 100).toFixed(1) + '%'
  return Number(value).toFixed(value < 10 ? 2 : 0) + (unit ? ` ${unit}` : '')
}

export function MetricCards({ onSelectMetric }: { onSelectMetric: (name: string) => void }) {
  const { overview, selectedMetric } = useMetricsStore()
  const cards = overview?.cards as Record<string, number> | undefined

  return (
    <div className="grid grid-cols-2 sm:grid-cols-3 lg:grid-cols-4 xl:grid-cols-6 2xl:grid-cols-12 gap-2.5">
      {CARDS.map((card) => {
        const isSelected = selectedMetric === card.metricName
        const color = card.accent

        return (
          <button
            key={card.metricName}
            onClick={() => onSelectMetric(card.metricName)}
            className={`text-left p-3.5 rounded-xl border transition-all group ${
              isSelected
                ? 'border-[var(--color-panel-border2)] bg-[var(--color-panel-hover)] glow-blue'
                : 'border-[var(--color-panel-border)] bg-[var(--color-panel-surface)] hover:border-[var(--color-panel-border2)] hover:bg-[var(--color-panel-hover)]'
            }`}
          >
            {/* Card title */}
            <p className="text-[10px] text-[var(--c-text-dim)] font-medium mb-2.5 group-hover:text-[var(--c-text-panel)] transition-colors">
              {card.label}
            </p>

            {card.kind === 'paired' ? (
              <div className="flex flex-col gap-1">
                {/* P50 row */}
                <div className="flex items-baseline justify-between gap-1">
                  <span className="text-[9px] text-[var(--c-text-dim)] font-mono w-6 shrink-0">P50</span>
                  <span className="text-base font-mono font-semibold leading-none" style={{ color }}>
                    {fmt(cards?.[card.keyP50], '') ?? <span className="text-[var(--color-panel-border2)]">—</span>}
                    {cards?.[card.keyP50] != null && card.unit && (
                      <span className="text-[9px] text-[var(--c-text-dim)] ml-0.5 font-normal">{card.unit}</span>
                    )}
                  </span>
                </div>
                {/* P95 row */}
                <div className="flex items-baseline justify-between gap-1">
                  <span className="text-[9px] text-[var(--c-text-dim)] font-mono w-6 shrink-0">P95</span>
                  <span className="text-base font-mono font-semibold leading-none" style={{ color }}>
                    {fmt(cards?.[card.keyP95], '') ?? <span className="text-[var(--color-panel-border2)]">—</span>}
                    {cards?.[card.keyP95] != null && card.unit && (
                      <span className="text-[9px] text-[var(--c-text-dim)] ml-0.5 font-normal">{card.unit}</span>
                    )}
                  </span>
                </div>
              </div>
            ) : (
              <p className="text-xl font-mono font-semibold leading-none" style={{ color }}>
                {cards?.[card.key] != null
                  ? fmt(cards[card.key], card.unit)
                  : <span className="text-[var(--color-panel-border2)] text-lg">—</span>}
              </p>
            )}
          </button>
        )
      })}
    </div>
  )
}
