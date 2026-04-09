'use client'
import { useRef } from 'react'
import { useSessionStore } from '@/stores/sessionStore'
import { useMetricsStore } from '@/stores/metricsStore'

const PCM_BYTES = 960 // 24kHz * 16-bit * 1ch * 20ms

/**
 * Captures real microphone audio and streams 20ms PCM frames over WebSocket.
 *
 * Frame format (frontend → backend):
 *   [4B big-endian seqNum][4B big-endian clientTs][960B 16-bit PCM @ 24kHz mono]
 *
 * Uses AudioWorklet running at 24kHz so the browser resamples the mic automatically.
 * Echo cancellation and noise suppression are requested to avoid feedback when TTS plays.
 *
 * Fault injection (read from metricsStore.faultConfig):
 *   - audioChunkIntervalMs: base interval between sends (default 20ms = real-time)
 *   - audioChunkStallEvery: every N chunks, inject a stall (0 = disabled)
 *   - audioChunkStallDurationMs: duration of each stall
 */
export function useAudioSimulation(
  sendText: (type: string, payload: Record<string, unknown>) => void,
  sendBinary: (data: ArrayBuffer) => void
) {
  const audioCtxRef    = useRef<AudioContext | null>(null)
  const streamRef      = useRef<MediaStream | null>(null)
  const workletNodeRef = useRef<AudioWorkletNode | null>(null)
  const sourceRef      = useRef<MediaStreamAudioSourceNode | null>(null)
  const silencerRef    = useRef<GainNode | null>(null)
  const seqRef         = useRef(0)
  const initPromiseRef = useRef<Promise<boolean> | null>(null)

  // Fault injection state
  const sendTimerRef   = useRef<ReturnType<typeof setInterval> | null>(null)
  const frameQueueRef  = useRef<ArrayBuffer[]>([])
  const sendCountRef   = useRef(0)

  const startSendLoop = () => {
    if (sendTimerRef.current) return

    const tick = () => {
      const { faultConfig } = useMetricsStore.getState()
      const stallEvery    = faultConfig.audioChunkStallEvery ?? 0
      const stallDuration = faultConfig.audioChunkStallDurationMs ?? 100
      const interval      = faultConfig.audioChunkIntervalMs ?? 20

      const frame = frameQueueRef.current.shift()
      if (!frame) {
        // No frames queued; schedule next tick at base interval
        sendTimerRef.current = setTimeout(tick, interval)
        return
      }

      sendBinary(frame)
      sendCountRef.current++

      // Check if this chunk triggers a stall
      if (stallEvery > 0 && sendCountRef.current % stallEvery === 0) {
        // Stall: pause sending for stallDuration, then resume
        sendTimerRef.current = setTimeout(tick, stallDuration)
      } else {
        sendTimerRef.current = setTimeout(tick, interval)
      }
    }

    tick()
  }

  const stopSendLoop = () => {
    if (sendTimerRef.current) {
      clearTimeout(sendTimerRef.current)
      sendTimerRef.current = null
    }
    frameQueueRef.current = []
    sendCountRef.current = 0
  }

  const initAudioStream = async (_sessionId: string): Promise<boolean> => {
    if (audioCtxRef.current && streamRef.current && workletNodeRef.current) {
      try {
        await audioCtxRef.current.resume()
      } catch {}
      if (!useSessionStore.getState().audioStreamActive) {
        seqRef.current = 0
        sendText('audio.stream.start', {})
        useSessionStore.getState().setAudioStreamActive(true)
        startSendLoop()
      }
      return true
    }

    if (initPromiseRef.current) return initPromiseRef.current

    initPromiseRef.current = (async () => {
      let stream: MediaStream | null = null
      let ctx: AudioContext | null = null

      try {
        // Create and resume AudioContext BEFORE any await so it is created within the
        // user-gesture call stack. If created after `await getUserMedia()` Chrome may
        // leave the context suspended (autoplay policy), causing MediaStreamSource to
        // deliver silent (all-zero) samples to the AudioWorklet.
        // No sampleRate override — use the hardware native rate (typically 48000 Hz).
        // Specifying 24000 triggers a Chrome bug where MediaStreamSource inputs are silent
        // in AudioWorklet. Downsampling to 24 kHz is done inside the worklet processor.
        ctx = new AudioContext()
        audioCtxRef.current = ctx
        await ctx.resume()
        console.log('[AudioCapture] ctx created, state:', ctx.state, 'sampleRate:', ctx.sampleRate)

        stream = await navigator.mediaDevices.getUserMedia({
          audio: {
            channelCount:     1,
            echoCancellation: true,
            noiseSuppression: true,
            autoGainControl:  true,
            // Do NOT constrain sampleRate here — not widely supported and may throw
            // OverconstrainedError. AudioContext at 24kHz handles resampling automatically.
          },
          video: false,
        })

        await ctx.audioWorklet.addModule('/audio-capture-processor.js')

        const liveCtx = ctx
        const source  = liveCtx.createMediaStreamSource(stream)
        const worklet = new AudioWorkletNode(liveCtx, 'audio-capture-processor')

        let frameCount = 0
        worklet.port.onmessage = (e: MessageEvent<ArrayBuffer>) => {
          frameCount++

          // Diagnostic: log ctx.state and max PCM value for first 5 frames
          if (frameCount <= 5) {
            const pcm = new Int16Array(e.data)
            const maxAbs = pcm.reduce((m, v) => Math.max(m, Math.abs(v)), 0)
            console.log(`[AudioCapture] frame #${frameCount} ctx.state=${liveCtx.state} maxAbsPCM=${maxAbs} pcmBytes=${e.data.byteLength}`)
          }

          if (!useSessionStore.getState().audioStreamActive) return

          const seqNum   = seqRef.current++
          const clientTs = Date.now() & 0x7fffffff // low 32 bits, signed-safe

          const frame = new ArrayBuffer(8 + PCM_BYTES)
          const view  = new DataView(frame)
          view.setInt32(0, seqNum,   false) // big-endian
          view.setInt32(4, clientTs, false)
          new Uint8Array(frame, 8).set(new Uint8Array(e.data))

          // Enqueue frame; the send loop handles timing + fault injection
          frameQueueRef.current.push(frame)
        }

        // Chrome's Web Audio pull model: AudioWorkletNode inputs are only filled when the
        // node's output has a path to the AudioContext destination. Connect through a
        // gain=0 node so mic audio reaches the worklet without any audible output.
        const silencer = liveCtx.createGain()
        silencer.gain.value = 0
        source.connect(worklet)
        worklet.connect(silencer)
        silencer.connect(liveCtx.destination)

        streamRef.current      = stream
        sourceRef.current      = source
        workletNodeRef.current = worklet
        silencerRef.current    = silencer

        seqRef.current = 0
        sendText('audio.stream.start', {})
        useSessionStore.getState().setAudioStreamActive(true)
        startSendLoop()
        return true
      } catch (err) {
        console.error('[AudioCapture] Failed to start mic:', err)
        stream?.getTracks().forEach((t) => t.stop())
        if (ctx) {
          try {
            await ctx.close()
          } catch {}
        }
        audioCtxRef.current = null
        streamRef.current = null
        sourceRef.current = null
        workletNodeRef.current = null
        silencerRef.current = null
        useSessionStore.getState().setAudioStreamActive(false)
        return false
      } finally {
        initPromiseRef.current = null
      }
    })()

    return initPromiseRef.current
  }

  const signalVadStart = () => {
    const ctx = audioCtxRef.current
    console.log('[AudioCapture] signalVadStart, ctx.state:', ctx?.state ?? 'null')
    ctx?.resume().then(() => {
      console.log('[AudioCapture] after resume(), ctx.state:', ctx.state)
    }).catch(() => {})
    sendText('audio.vad_start', {})
    useSessionStore.getState().setSpeaking(true)
    useSessionStore.getState().setAsrPartialText('')
  }

  const signalVadEnd = () => {
    sendText('audio.vad_end', {})
    useSessionStore.getState().setSpeaking(false)
  }

  const stopAudioStream = () => {
    stopSendLoop()

    // Disconnect the audio graph
    sourceRef.current?.disconnect()
    sourceRef.current = null
    workletNodeRef.current?.disconnect()
    workletNodeRef.current = null
    silencerRef.current?.disconnect()
    silencerRef.current = null

    // Stop all mic tracks
    streamRef.current?.getTracks().forEach((t) => t.stop())
    streamRef.current = null

    // Close AudioContext
    audioCtxRef.current?.close()
    audioCtxRef.current = null

    seqRef.current = 0
    useSessionStore.getState().setAudioStreamActive(false)
    useSessionStore.getState().setSpeaking(false)
    useSessionStore.getState().setAsrPartialText('')
  }

  return { initAudioStream, signalVadStart, signalVadEnd, stopAudioStream }
}
