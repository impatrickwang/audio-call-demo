'use client'
import { createContext, useContext, useEffect, useRef, useCallback, ReactNode } from 'react'
import React from 'react'
import { useSessionStore } from '@/stores/sessionStore'
import { useTraceStore } from '@/stores/traceStore'
import { useTtsPlayback } from '@/hooks/useTtsPlayback'
import { WsMessage } from '@/lib/types'

interface WsSendApi {
  sendMessage: (type: string, payload: Record<string, unknown>) => void
  sendBinary: (data: ArrayBuffer) => void
  warmUpAudio: () => void
}

const WebSocketContext = createContext<WsSendApi>({
  sendMessage: () => {},
  sendBinary: () => {},
  warmUpAudio: () => {},
})

export function WebSocketProvider({ children }: { children: ReactNode }) {
  const sessionId = useSessionStore((s) => s.sessionId)
  const wsRef = useRef<WebSocket | null>(null)
  const tts = useTtsPlayback()

  useEffect(() => {
    if (!sessionId) {
      if (wsRef.current) {
        wsRef.current.close()
        wsRef.current = null
      }
      return
    }

    const ws = new WebSocket(`ws://localhost:8080/ws/sessions/${sessionId}`)
    wsRef.current = ws
    ws.binaryType = 'arraybuffer'

    ws.onmessage = (e) => {
      // Binary frame → TTS audio
      if (e.data instanceof ArrayBuffer) {
        if (tts.activeRef.current) {
          tts.onTtsAudioFrame(e.data)
        }
        return
      }
      try {
        const msg: WsMessage = JSON.parse(e.data)
        handleMessage(msg, useSessionStore.getState(), useTraceStore.getState(), tts)
      } catch (err) {
        console.error('WS parse error', err)
      }
    }

    ws.onclose = () => {
      useSessionStore.getState().setStatus('CLOSED')
    }

    ws.onerror = (e) => {
      console.error('WS error', e)
    }

    return () => {
      ws.close()
      wsRef.current = null
    }
  }, [sessionId])

  const sendMessage = useCallback((type: string, payload: Record<string, unknown>) => {
    const ws = wsRef.current
    if (!ws || ws.readyState !== WebSocket.OPEN) return
    ws.send(JSON.stringify({ type, sessionId, ts: Date.now(), payload }))
  }, [sessionId])

  const sendBinary = useCallback((data: ArrayBuffer) => {
    const ws = wsRef.current
    if (!ws || ws.readyState !== WebSocket.OPEN) return
    ws.send(data)
  }, [])

  return React.createElement(
    WebSocketContext.Provider,
    { value: { sendMessage, sendBinary, warmUpAudio: tts.warmUp } },
    children
  )
}

export function useWebSocketSend(): WsSendApi {
  return useContext(WebSocketContext)
}

function handleMessage(
  msg: WsMessage,
  store: ReturnType<typeof useSessionStore.getState>,
  traceStore: ReturnType<typeof useTraceStore.getState>,
  tts: ReturnType<typeof useTtsPlayback>
) {
  const p = msg.payload

  switch (msg.type) {
    case 'session.opened':
      store.setStatus('OPENED')
      break

    case 'session.closed':
      store.setStatus('CLOSED')
      store.setSessionId(null)  // triggers useEffect cleanup → WS closed
      break

    case 'response.started': {
      const turnId = p.turnId as string
      const responseId = p.responseId as string
      store.setActiveTurnId(turnId)
      store.setActiveResponseId(responseId)
      store.startAssistantMessage(turnId, responseId)
      break
    }

    case 'response.text.delta': {
      const responseId = p.responseId as string
      const delta = p.textDelta as string
      store.appendStreamingText(responseId, delta)
      break
    }

    case 'response.completed': {
      const responseId = p.responseId as string
      store.finalizeResponse(responseId, 'COMPLETED')
      break
    }

    case 'response.canceled': {
      const responseId = p.responseId as string
      store.finalizeResponse(responseId, 'CANCELED')
      break
    }

    case 'response.timeout': {
      const responseId = p.responseId as string
      store.finalizeResponse(responseId, 'TIMEOUT')
      break
    }

    case 'trace.span.upsert':
      traceStore.upsertSpan(p as any)
      break

    case 'trace.event':
      traceStore.addEvent(p as any)
      break

    case 'request.started': {
      const turnId = p.turnId as string
      store.setActiveTurnIdForVoice(turnId)
      store.setAsrPartialText('')  // reset accumulator for new VAD cycle
      store.addUserMessage(turnId, '')
      break
    }

    case 'request.asr_partial': {
      const newChunk = p.text as string
      const voiceTurnId = store.activeTurnIdForVoice
      const accumulated = store.asrPartialText + newChunk
      store.setAsrPartialText(accumulated)
      if (voiceTurnId) {
        store.updateVoiceTurnText(voiceTurnId, `[识别中] ${accumulated}`)
      }
      break
    }

    case 'request.completed': {
      const transcript = p.transcript as string
      const voiceTurnId = store.activeTurnIdForVoice
      store.setAsrPartialText('')
      if (voiceTurnId) {
        store.updateVoiceTurnText(voiceTurnId, transcript)
      }
      break
    }

    case 'tts.started':
      tts.onTtsStarted()
      break

    case 'tts.ended':
    case 'tts.interrupted':
      tts.onTtsStopped()
      break

    case 'error':
      console.error('WS server error', p)
      break
  }
}
