'use client'
import { useEffect, useRef } from 'react'
import { useSessionStore } from '@/stores/sessionStore'
import { ResponseStatus } from '@/lib/types'

const statusBadge: Record<ResponseStatus, { label: string; color: string }> = {
  CREATED:   { label: '···',    color: 'text-slate-400' },
  STREAMING: { label: '输出中', color: 'text-[var(--c-accent)]' },
  CANCELING: { label: '取消中', color: 'text-[var(--c-amber)]' },
  CANCELED:  { label: '已中断', color: 'text-[var(--c-orange)]' },
  COMPLETED: { label: '完成',   color: 'text-[var(--c-green)]' },
  TIMEOUT:   { label: '超时',   color: 'text-[var(--c-red)]' },
}

export function MessageList() {
  const messages = useSessionStore((s) => s.messages)
  const bottomRef = useRef<HTMLDivElement>(null)

  useEffect(() => {
    bottomRef.current?.scrollIntoView({ behavior: 'smooth' })
  }, [messages])

  if (messages.length === 0) {
    return (
      <div className="flex-1 flex flex-col items-center justify-center gap-3 p-8">
        <div className="w-12 h-12 rounded-2xl bg-slate-50 border border-slate-100 flex items-center justify-center">
          <svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="#94a3b8" strokeWidth="1.5" strokeLinecap="round" strokeLinejoin="round">
            <path d="M21 15a2 2 0 0 1-2 2H7l-4 4V5a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2z"/>
          </svg>
        </div>
        <div className="text-center">
          <p className="text-sm font-medium text-slate-500">发送消息开始对话</p>
          <p className="text-xs text-slate-400 mt-0.5">开始会话后即可与 Agent 交流</p>
        </div>
      </div>
    )
  }

  return (
    <div className="flex-1 overflow-y-auto p-4 space-y-4 scroll-light">
      {messages.map((msg, i) => (
        <div
          key={i}
          className={`flex fade-up ${msg.role === 'user' ? 'justify-end' : 'justify-start'}`}
        >
          {/* Avatar for assistant */}
          {msg.role === 'assistant' && (
            <div className="shrink-0 w-7 h-7 rounded-full bg-slate-800 flex items-center justify-center mr-2 mt-0.5">
              <span className="text-[10px] font-bold text-white">AI</span>
            </div>
          )}

          <div className={`flex flex-col gap-1 max-w-[72%] ${msg.role === 'user' ? 'items-end' : 'items-start'}`}>
            <div
              className={`px-3.5 py-2.5 text-sm leading-relaxed whitespace-pre-wrap ${
                msg.role === 'user'
                  ? 'bg-slate-800 text-white rounded-2xl rounded-br-md'
                  : 'bg-slate-50 text-slate-800 rounded-2xl rounded-bl-md border border-slate-100'
              }`}
            >
              {msg.text
                ? msg.text
                : msg.role === 'assistant'
                  ? <span className="inline-block w-1 h-4 bg-slate-400 rounded-sm blink" />
                  : ''}
            </div>

            {msg.role === 'assistant' && msg.responseStatus && msg.responseStatus !== 'STREAMING' && msg.responseStatus !== 'CREATED' && (
              <span className={`text-[10px] font-medium font-mono ${statusBadge[msg.responseStatus].color}`}>
                {statusBadge[msg.responseStatus].label}
              </span>
            )}
          </div>
        </div>
      ))}
      <div ref={bottomRef} />
    </div>
  )
}
