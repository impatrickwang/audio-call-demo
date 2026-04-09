'use client'
import { useState, KeyboardEvent, useEffect } from 'react'
import { useSessionStore } from '@/stores/sessionStore'
import { useSession } from '@/hooks/useSession'
import { useWebSocketSend } from '@/hooks/useWebSocket'
import { useAudioSimulation } from '@/hooks/useAudioSimulation'

export function MessageInput() {
  const [text, setText] = useState('')
  const status = useSessionStore((s) => s.status)
  const sessionId = useSessionStore((s) => s.sessionId)
  const audioStreamActive = useSessionStore((s) => s.audioStreamActive)
  const speaking = useSessionStore((s) => s.speaking)
  const asrPartialText = useSessionStore((s) => s.asrPartialText)
  const ttsPlaying = useSessionStore((s) => s.ttsPlaying)
  const { send, sendMessage, sendBinary } = useSession()
  const { warmUpAudio } = useWebSocketSend()
  const { initAudioStream, signalVadStart, signalVadEnd, stopAudioStream } = useAudioSimulation(sendMessage, sendBinary)

  // Tear down capture when session closes
  useEffect(() => {
    if (status !== 'OPENED' && audioStreamActive) {
      stopAudioStream()
    }
  }, [status, audioStreamActive, stopAudioStream])

  const disabled = status !== 'OPENED'

  const handleSend = () => {
    const trimmed = text.trim()
    if (!trimmed || disabled) return
    send(trimmed)
    setText('')
  }

  const handleKeyDown = (e: KeyboardEvent<HTMLTextAreaElement>) => {
    if (e.key === 'Enter' && !e.shiftKey) {
      e.preventDefault()
      handleSend()
    }
  }

  const handleStartSpeaking = async () => {
    warmUpAudio()
    if (!sessionId) return

    if (!audioStreamActive) {
      const ready = await initAudioStream(sessionId)
      if (!ready) return
    }

    signalVadStart()
  }

  return (
    <div className="shrink-0 border-t border-slate-100 p-3">
      {/* Voice control bar */}
      {status === 'OPENED' && (
        <div className="flex items-center gap-2 mb-2">
          <button
            onClick={handleStartSpeaking}
            disabled={speaking}
            className={`text-xs px-2.5 py-1 rounded-md font-mono transition-all ${
              speaking
                ? 'bg-green-200 text-green-700 cursor-default'
                : 'bg-green-100 text-green-600 hover:bg-green-200'
            }`}
          >
            {speaking ? '● 说话中' : '▶ 开始说话'}
          </button>
          {speaking && (
            <button
              onClick={signalVadEnd}
              className="text-xs px-2.5 py-1 rounded-md font-mono bg-orange-100 text-orange-600 hover:bg-orange-200 transition-all"
            >
              ⏹ 停止说话
            </button>
          )}
          {asrPartialText && (
            <span className="text-xs text-slate-400 italic truncate max-w-[200px]" title={asrPartialText}>
              识别中: {asrPartialText}
            </span>
          )}
          {ttsPlaying && !speaking && (
            <span className="text-xs text-blue-500 font-mono flex items-center gap-1">
              <span className="w-1.5 h-1.5 rounded-full bg-blue-500 animate-pulse" />
              播放中
            </span>
          )}
        </div>
      )}

      <div className={`flex gap-2 items-end rounded-xl border transition-all ${
        disabled
          ? 'bg-slate-50 border-slate-200'
          : 'bg-white border-slate-200 focus-within:border-slate-400 focus-within:shadow-sm'
      }`}>
        <textarea
          value={text}
          onChange={(e) => setText(e.target.value)}
          onKeyDown={handleKeyDown}
          disabled={disabled}
          placeholder={disabled ? '请先开始会话…' : '输入消息，Enter 发送，Shift+Enter 换行'}
          rows={2}
          className="flex-1 bg-transparent px-3 py-2.5 text-sm text-slate-800 placeholder:text-slate-400
                     resize-none focus:outline-none disabled:cursor-not-allowed"
        />
        <button
          onClick={handleSend}
          disabled={disabled || !text.trim()}
          aria-label="发送"
          className="shrink-0 mb-2 mr-2 w-8 h-8 rounded-lg flex items-center justify-center
                     bg-slate-800 text-white hover:bg-slate-700 active:scale-95
                     disabled:opacity-30 disabled:cursor-not-allowed transition-all"
        >
          <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2.5" strokeLinecap="round" strokeLinejoin="round">
            <line x1="22" y1="2" x2="11" y2="13"/><polygon points="22 2 15 22 11 13 2 9 22 2"/>
          </svg>
        </button>
      </div>
      <p className="text-[10px] text-slate-400 mt-1.5 px-1">Enter 发送 · Shift+Enter 换行</p>
    </div>
  )
}
