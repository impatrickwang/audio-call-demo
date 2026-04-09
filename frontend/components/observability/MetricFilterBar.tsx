'use client'
import { useMetricsStore } from '@/stores/metricsStore'
import { AGENT_IDS, MODEL_NAMES, TOOL_NAMES, AgentId } from '@/lib/types'

const SELECT_CLS =
  'bg-[var(--color-panel)] border border-[var(--color-panel-border2)] rounded-md ' +
  'px-2.5 py-1.5 text-xs font-mono text-[var(--c-text-panel)] w-40 ' +
  'focus:outline-none focus:border-[var(--c-accent)] focus:ring-1 focus:ring-[var(--c-accent)]/20 ' +
  'transition-colors cursor-pointer'

export function MetricFilterBar({ onApply }: { onApply: () => void }) {
  const { filters, setFilters } = useMetricsStore()

  return (
    <div className="flex flex-wrap items-end gap-3 p-4 bg-[var(--color-panel-surface)] border border-[var(--color-panel-border)] rounded-xl">
      <div className="flex items-center gap-1.5 mr-1">
        <svg width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="var(--c-text-dim)" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round">
          <polygon points="22 3 2 3 10 12.46 10 19 14 21 14 12.46 22 3"/>
        </svg>
        <span className="text-[10px] font-semibold uppercase tracking-widest text-[var(--c-text-dim)]">筛选</span>
      </div>

      {/* agentId — required, no "all" option */}
      <div className="flex flex-col gap-1">
        <label className="text-[10px] font-mono text-[var(--c-text-dim)]">
          agentId <span className="text-[var(--c-accent)]">*</span>
        </label>
        <select
          value={filters.agentId}
          onChange={(e) => setFilters({ agentId: e.target.value as AgentId })}
          className={SELECT_CLS}
        >
          {AGENT_IDS.map((id) => (
            <option key={id} value={id}>{id}</option>
          ))}
        </select>
      </div>

      {/* modelName — optional */}
      <div className="flex flex-col gap-1">
        <label className="text-[10px] font-mono text-[var(--c-text-dim)]">modelName</label>
        <select
          value={filters.modelName}
          onChange={(e) => setFilters({ modelName: e.target.value })}
          className={SELECT_CLS}
        >
          <option value="">全部</option>
          {MODEL_NAMES.map((name) => (
            <option key={name} value={name}>{name}</option>
          ))}
        </select>
      </div>

      {/* toolName — optional */}
      <div className="flex flex-col gap-1">
        <label className="text-[10px] font-mono text-[var(--c-text-dim)]">toolName</label>
        <select
          value={filters.toolName}
          onChange={(e) => setFilters({ toolName: e.target.value })}
          className={SELECT_CLS}
        >
          <option value="">全部</option>
          {TOOL_NAMES.map((name) => (
            <option key={name} value={name}>{name}</option>
          ))}
        </select>
      </div>

      <button
        onClick={onApply}
        className="px-4 py-1.5 text-xs font-semibold bg-[var(--c-accent)] text-white rounded-md
                   hover:opacity-90 active:scale-95 transition-all self-end"
      >
        应用
      </button>
    </div>
  )
}
