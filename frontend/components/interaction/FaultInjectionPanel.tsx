'use client'
import { useEffect } from 'react'
import { useMetricsStore } from '@/stores/metricsStore'
import { FaultConfig } from '@/lib/types'

export function FaultInjectionPanel() {
  const { faultConfig, fetchFaultConfig, saveFaultConfig } = useMetricsStore()

  useEffect(() => { fetchFaultConfig() }, [])

  const update = (patch: Partial<FaultConfig>) => {
    saveFaultConfig({ ...faultConfig, ...patch })
  }

  return (
    <div className="px-4 py-4">
      <p className="text-xs font-semibold tracking-widest uppercase text-[var(--c-amber)] mb-4">
        故障注入
      </p>

      <div className="space-y-4">
        <SliderField
          label="首Token延迟"
          hint="TTFT 异常"
          value={faultConfig.extraFirstTokenDelayMs}
          max={5000}
          onChange={(v) => update({ extraFirstTokenDelayMs: v })}
        />
        <SliderField
          label="Token 速率"
          hint="输出变慢"
          value={faultConfig.extraTokenIntervalMs}
          max={2000}
          onChange={(v) => update({ extraTokenIntervalMs: v })}
        />
        <SliderField
          label="工具延迟"
          hint="Tool 超时"
          value={faultConfig.extraToolDelayMs}
          max={5000}
          onChange={(v) => update({ extraToolDelayMs: v })}
        />
        <ToggleRow
          label="晚到事件"
          value={faultConfig.emitLateEventsAfterCancel}
          onChange={(v) => update({ emitLateEventsAfterCancel: v })}
        />
        <ToggleRow
          label="强制超时"
          value={faultConfig.forceTimeout}
          onChange={(v) => update({ forceTimeout: v })}
        />
      </div>

      <p className="text-xs font-semibold tracking-widest uppercase text-[var(--c-amber)] mt-6 mb-4">
        音频上送
      </p>
      <div className="space-y-4">
        <SliderField
          label="块间隔"
          hint="模拟发送频率"
          value={faultConfig.audioChunkIntervalMs ?? 20}
          min={10}
          max={200}
          step={10}
          onChange={(v) => update({ audioChunkIntervalMs: v })}
        />
        <SliderField
          label="Stall 频率"
          hint="每N块卡顿一次(0=关)"
          value={faultConfig.audioChunkStallEvery ?? 0}
          min={0}
          max={20}
          step={1}
          unit=""
          onChange={(v) => update({ audioChunkStallEvery: v })}
        />
        <SliderField
          label="Stall 时长"
          hint="卡顿持续时长"
          value={faultConfig.audioChunkStallDurationMs ?? 100}
          min={50}
          max={2000}
          step={50}
          onChange={(v) => update({ audioChunkStallDurationMs: v })}
        />
      </div>

      <p className="text-xs font-semibold tracking-widest uppercase text-[var(--c-amber)] mt-6 mb-4">
        ASR 延迟
      </p>
      <div className="space-y-4">
        <SliderField
          label="Streaming Lag"
          hint="首个 partial 延迟"
          value={faultConfig.asrStreamingLagMs ?? 300}
          min={0}
          max={2000}
          step={100}
          onChange={(v) => update({ asrStreamingLagMs: v })}
        />
        <SliderField
          label="ASR Latency"
          hint="vad_end → asr.final"
          value={faultConfig.asrLatencyMs ?? 200}
          min={50}
          max={3000}
          step={50}
          onChange={(v) => update({ asrLatencyMs: v })}
        />
      </div>

      <p className="text-xs font-semibold tracking-widest uppercase text-[var(--c-amber)] mt-6 mb-4">
        TTS 延迟
      </p>
      <div className="space-y-4">
        <ToggleRow
          label="启用 TTS"
          value={faultConfig.ttsEnabled ?? true}
          onChange={(v) => update({ ttsEnabled: v })}
        />
        <SliderField
          label="首帧音频延迟"
          hint="首个 text.delta → 首帧音频"
          value={faultConfig.ttsFirstAudioLatencyMs ?? 300}
          min={0}
          max={3000}
          step={100}
          onChange={(v) => update({ ttsFirstAudioLatencyMs: v })}
        />
        <SliderField
          label="Chunk 间隔"
          hint="音频帧返回间隔"
          value={faultConfig.ttsChunkIntervalMs ?? 200}
          min={50}
          max={1000}
          step={50}
          onChange={(v) => update({ ttsChunkIntervalMs: v })}
        />
        <SliderField
          label="Chunk 大小"
          hint="每帧 20ms"
          value={faultConfig.ttsFramesPerChunk ?? 10}
          min={1}
          max={20}
          step={1}
          unit="帧"
          onChange={(v) => update({ ttsFramesPerChunk: v })}
        />
        <SliderField
          label="间隔抖动"
          hint="±随机偏移"
          value={faultConfig.ttsChunkIntervalJitterMs ?? 0}
          min={0}
          max={500}
          step={10}
          onChange={(v) => update({ ttsChunkIntervalJitterMs: v })}
        />
      </div>
    </div>
  )
}

function SliderField({
  label, hint, value, min = 0, max, step = 100, unit = 'ms', onChange,
}: {
  label: string; hint?: string; value: number; min?: number; max: number; step?: number; unit?: string; onChange: (v: number) => void
}) {
  const pct = ((value - min) / (max - min)) * 100
  return (
    <div>
      <div className="flex justify-between items-baseline mb-2">
        <div className="flex items-baseline gap-1.5">
          <span className="text-sm text-[var(--c-text-panel)]">{label}</span>
          {hint && <span className="text-[10px] text-[var(--c-text-dim)]">{hint}</span>}
        </div>
        <span className="text-sm font-mono text-[var(--c-amber)]">
          {value}{unit && <span className="text-[var(--c-text-dim)] ml-0.5 text-xs">{unit}</span>}
        </span>
      </div>
      <div className="relative h-1.5 rounded-full bg-[var(--color-panel-border2)]">
        <div
          className="absolute left-0 top-0 h-full rounded-full bg-[var(--c-amber)] transition-all"
          style={{ width: `${pct}%` }}
        />
        <input
          type="range" min={min} max={max} step={step} value={value}
          onChange={(e) => onChange(Number(e.target.value))}
          className="absolute inset-0 w-full h-full opacity-0 cursor-pointer"
        />
      </div>
    </div>
  )
}

function ToggleRow({
  label, value, onChange,
}: {
  label: string; value: boolean; onChange: (v: boolean) => void
}) {
  return (
    <div className="flex items-center justify-between">
      <span className="text-sm text-[var(--c-text-panel)]">{label}</span>
      <button
        onClick={() => onChange(!value)}
        role="switch"
        aria-checked={value}
        className={`relative inline-flex h-5 w-9 items-center rounded-full transition-colors focus:outline-none ${
          value
            ? 'bg-[var(--c-amber)] glow-amber'
            : 'bg-[var(--color-panel-border2)]'
        }`}
      >
        <span
          className={`inline-block h-3.5 w-3.5 transform rounded-full bg-white shadow-sm transition-transform ${
            value ? 'translate-x-4' : 'translate-x-0.5'
          }`}
        />
      </button>
    </div>
  )
}
