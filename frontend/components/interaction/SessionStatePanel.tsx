'use client'
import { useSessionStore } from '@/stores/sessionStore'

export function SessionStatePanel() {
  const { sessionId, agentId, activeTurnId, activeResponseId } = useSessionStore()

  const fields = [
    { label: 'session',  value: sessionId },
    { label: 'agent',    value: agentId },
    { label: 'turn',     value: activeTurnId },
    { label: 'response', value: activeResponseId },
  ]

  return (
    <div className="px-4 py-4">
      <p className="text-xs font-semibold tracking-widest uppercase text-[var(--c-text-dim)] mb-3">
        会话状态
      </p>
      <div className="space-y-2.5">
        {fields.map(({ label, value }) => (
          <div key={label} className="flex items-start gap-2">
            <span className="w-20 shrink-0 text-xs font-medium text-[var(--c-text-dim)]">{label}</span>
            <span className="text-xs font-mono text-[var(--c-text-panel)] truncate">
              {value ?? <span className="text-[var(--c-text-dim)]">—</span>}
            </span>
          </div>
        ))}
      </div>
    </div>
  )
}
