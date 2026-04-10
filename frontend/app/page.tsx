'use client'
import { SessionControlPanel } from '@/components/interaction/SessionControlPanel'
import { MessageList } from '@/components/interaction/MessageList'
import { MessageInput } from '@/components/interaction/MessageInput'
import { SessionStatePanel } from '@/components/interaction/SessionStatePanel'
import { TraceTreePanel } from '@/components/interaction/TraceTreePanel'
import { FaultInjectionPanel } from '@/components/interaction/FaultInjectionPanel'
import { WebSocketProvider } from '@/hooks/useWebSocket'
import { ResizableSidebar } from '@/components/interaction/ResizableSidebar'

export default function Home() {
  return (
    <WebSocketProvider>
    <div className="h-screen flex flex-col overflow-hidden bg-white">
      {/* ── Top bar ─────────────────────────────────────── */}
      <header
        className="shrink-0 flex items-center gap-4 px-4 py-2.5 border-b border-[#e5e7eb]"
        style={{ background: 'linear-gradient(to right, #ffffff, #f8fafc)' }}
      >
        <div className="flex items-center gap-2">
          <span className="text-sm font-semibold text-slate-800 tracking-tight">语音电话</span>
          <span className="text-[10px] font-medium px-1.5 py-0.5 bg-slate-100 text-slate-500 rounded-full tracking-widest uppercase">
            Demo
          </span>
        </div>
        <div className="flex-1 min-w-0">
          <SessionControlPanel />
        </div>
        <a
          href="/observability"
          className="shrink-0 flex items-center gap-1 text-xs font-medium text-[var(--c-accent)] hover:opacity-80 transition-opacity"
        >
          可观测性
          <svg width="12" height="12" viewBox="0 0 12 12" fill="none">
            <path d="M2 6h8M7 3l3 3-3 3" stroke="currentColor" strokeWidth="1.5" strokeLinecap="round" strokeLinejoin="round"/>
          </svg>
        </a>
      </header>

      {/* ── Body: chat + inspector ───────────────────────── */}
      <div className="flex-1 flex min-h-0">
        {/* Chat area */}
        <div className="flex-1 flex flex-col min-w-0 min-h-0">
          <MessageList />
          <MessageInput />
        </div>

        {/* Inspector sidebar */}
        <ResizableSidebar defaultWidth={320} minWidth={200} maxWidth={900}>
          <div className="shrink-0 flex items-center gap-1.5 px-4 py-2.5 border-b border-[var(--color-panel-border)]">
            <span className="w-1.5 h-1.5 rounded-full bg-[var(--c-green)] pulse-dot" />
            <span className="text-xs font-semibold tracking-widest uppercase text-[var(--c-text-dim)]">
              Inspector
            </span>
          </div>
          <div className="flex-1 flex flex-col gap-0 divide-y divide-[var(--color-panel-border)]">
            <SessionStatePanel />
            <FaultInjectionPanel />
            <TraceTreePanel />
          </div>
        </ResizableSidebar>
      </div>
    </div>
    </WebSocketProvider>
  )
}
