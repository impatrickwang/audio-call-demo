'use client'
import { useCallback } from 'react'
import { createSession } from '@/lib/api'
import { useSessionStore } from '@/stores/sessionStore'
import { useWebSocketSend } from './useWebSocket'

export function useSession() {
  const store = useSessionStore()
  const { sendMessage, sendBinary } = useWebSocketSend()

  const start = useCallback(async (agentId: string) => {
    store.reset()
    store.setAgentId(agentId as any)
    const { sessionId } = await createSession(agentId)
    store.setSessionId(sessionId)
  }, [store])

  const send = useCallback((text: string) => {
    if (!store.sessionId || store.status !== 'OPENED') return
    const fakeTurnId = `local_${Date.now()}`
    store.addUserMessage(fakeTurnId, text)
    sendMessage('user.message', { text })
  }, [store, sendMessage])

  const close = useCallback(() => {
    sendMessage('session.close', {})
  }, [sendMessage])

  return { start, send, close, sendMessage, sendBinary }
}
