'use client'
import { useSessionStore } from '@/stores/sessionStore'
import { useSession } from '@/hooks/useSession'
import { AGENT_IDS, AgentId } from '@/lib/types'

const STATUS_STYLE: Record<string, { dot: string; label: string }> = {
  OPENED:  { dot: 'bg-[var(--c-green)] pulse-dot', label: '已连接' },
  CLOSED:  { dot: 'bg-slate-400',                  label: '未连接' },
  OPENING: { dot: 'bg-[var(--c-amber)] pulse-dot', label: '连接中' },
}

export function SessionControlPanel() {
  const { agentId, status, sessionId, setAgentId } = useSessionStore()
  const { start, close } = useSession()

  const s = STATUS_STYLE[status] ?? STATUS_STYLE.CLOSED

  return (
    <div className="flex items-center gap-3 flex-wrap">
      {/* Agent selector */}
      <select
        value={agentId}
        onChange={(e) => setAgentId(e.target.value as AgentId)}
        disabled={status === 'OPENED'}
        className="border border-slate-200 rounded-md px-2.5 py-1 text-xs font-medium bg-white text-slate-700
                   hover:border-slate-300 focus:outline-none focus:ring-2 focus:ring-[var(--c-accent)]/30
                   disabled:opacity-50 disabled:cursor-not-allowed transition-colors"
      >
        {AGENT_IDS.map((id) => (
          <option key={id} value={id}>{id}</option>
        ))}
      </select>

      {/* Action button */}
      {status !== 'OPENED' ? (
        <button
          onClick={() => start(agentId)}
          className="px-3 py-1 text-xs font-semibold bg-[var(--c-accent)] text-white rounded-md
                     hover:opacity-90 active:scale-95 transition-all shadow-sm"
        >
          开始会话
        </button>
      ) : (
        <button
          onClick={close}
          className="px-3 py-1 text-xs font-semibold bg-[var(--c-red)] text-white rounded-md
                     hover:opacity-90 active:scale-95 transition-all shadow-sm"
        >
          关闭会话
        </button>
      )}

      {/* Status pill */}
      <div className="flex items-center gap-1.5">
        <span className={`w-1.5 h-1.5 rounded-full shrink-0 ${s.dot}`} />
        <span className="text-xs text-slate-500 font-medium">{s.label}</span>
      </div>

      {/* Session ID */}
      {sessionId && (
        <span className="text-[10px] font-mono text-slate-400 bg-slate-50 px-2 py-0.5 rounded truncate max-w-36">
          {sessionId}
        </span>
      )}
    </div>
  )
}
