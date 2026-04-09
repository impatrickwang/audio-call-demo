'use client'
import { useRef, useCallback } from 'react'
import { useSessionStore } from '@/stores/sessionStore'

const TTS_SAMPLE_RATE = 24000
const TTS_HEADER_BYTES = 8   // 4B seqNum + 4B serverTs

/**
 * Plays TTS audio frames received as binary WebSocket messages.
 *
 * Frame format (backend → frontend):
 *   [4B big-endian seqNum][4B big-endian serverTs][9600B 16-bit PCM @ 24kHz mono]
 *
 * Uses a single persistent AudioContext created during a user gesture (warmUp) so
 * the context is always in "running" state when frames arrive.
 */
export function useTtsPlayback() {
  const audioCtxRef     = useRef<AudioContext | null>(null)
  const nextPlayTimeRef = useRef<number>(0)
  const activeRef       = useRef(false)

  /** Call this once during a user gesture to put AudioContext in running state. */
  const warmUp = useCallback(() => {
    if (audioCtxRef.current && audioCtxRef.current.state !== 'closed') return
    const ctx = new AudioContext({ sampleRate: TTS_SAMPLE_RATE })
    audioCtxRef.current = ctx
    // Immediately resume so it's in "running" state before TTS arrives
    ctx.resume().catch(() => {})
  }, [])

  const onTtsStarted = useCallback(() => {
    // Reuse warm context; create one if warmUp was never called.
    // onTtsStarted is also called from a WS message (not a user gesture), so we cannot
    // rely solely on resume() here — playback audio is pre-warmed via warmUp() which
    // must be triggered from a user gesture in the caller.
    if (!audioCtxRef.current || audioCtxRef.current.state === 'closed') {
      const ctx = new AudioContext({ sampleRate: TTS_SAMPLE_RATE })
      audioCtxRef.current = ctx
      ctx.resume().catch(() => {})
    } else if (audioCtxRef.current.state === 'suspended') {
      audioCtxRef.current.resume().catch(() => {})
    }
    nextPlayTimeRef.current = audioCtxRef.current.currentTime
    activeRef.current = true
    useSessionStore.getState().setTtsPlaying(true)
  }, [])

  const onTtsAudioFrame = useCallback((data: ArrayBuffer) => {
    const ctx = audioCtxRef.current
    if (!activeRef.current || !ctx || ctx.state === 'closed') return

    const pcmBytes = data.byteLength - TTS_HEADER_BYTES
    if (pcmBytes <= 0) return

    // 16-bit PCM → Float32
    const samples  = pcmBytes / 2
    const int16    = new Int16Array(data, TTS_HEADER_BYTES, samples)
    const audioBuf = ctx.createBuffer(1, samples, TTS_SAMPLE_RATE)
    const f32      = audioBuf.getChannelData(0)
    for (let i = 0; i < samples; i++) {
      f32[i] = int16[i] / 32768
    }

    // Schedule gapless playback; if context is still warming up, currentTime will
    // catch up and startAt will be "now", avoiding silence gaps.
    const startAt = Math.max(ctx.currentTime + 0.01, nextPlayTimeRef.current)
    const source  = ctx.createBufferSource()
    source.buffer = audioBuf
    source.connect(ctx.destination)
    source.start(startAt)
    nextPlayTimeRef.current = startAt + audioBuf.duration
  }, [])

  const onTtsStopped = useCallback(() => {
    activeRef.current = false
    useSessionStore.getState().setTtsPlaying(false)
    // Keep AudioContext alive for next TTS session; just reset the playhead
    nextPlayTimeRef.current = 0
  }, [])

  return { warmUp, onTtsStarted, onTtsAudioFrame, onTtsStopped, activeRef }
}
