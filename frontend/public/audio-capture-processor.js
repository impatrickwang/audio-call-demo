/**
 * AudioWorklet processor: captures mic at the hardware native sample rate and
 * downsamples to 24 kHz before emitting 20 ms frames (480 samples = 960 bytes Int16).
 *
 * The AudioWorkletProcessor global `sampleRate` reflects the AudioContext rate.
 * We create the context without a sampleRate override so it uses the hardware rate
 * (typically 48000 Hz on macOS/Windows/Linux).  Simple averaging decimation
 * (48000 → 24000 = ratio 2) avoids the Chrome bug where MediaStreamSource inputs
 * are silent when the AudioContext sample rate differs from the hardware rate.
 */

const TARGET_RATE   = 24000
const FRAME_SAMPLES = 480  // 20 ms × 24000 Hz

class AudioCaptureProcessor extends AudioWorkletProcessor {
  constructor () {
    super()
    // sampleRate is the AudioWorkletGlobalScope global (= AudioContext.sampleRate)
    this._ratio  = sampleRate / TARGET_RATE   // e.g. 48000/24000 = 2.0
    this._outBuf = new Float32Array(FRAME_SAMPLES)
    this._outFill = 0
    this._inAccum = 0.0
    this._inCount = 0
  }

  process (inputs) {
    const channel = inputs[0]?.[0]
    if (!channel) return true

    for (let i = 0; i < channel.length; i++) {
      this._inAccum += channel[i]
      this._inCount++

      if (this._inCount >= this._ratio) {
        // Average input samples → one output sample (simple anti-aliasing)
        this._outBuf[this._outFill++] = this._inAccum / this._inCount
        this._inAccum = 0
        this._inCount = 0

        if (this._outFill === FRAME_SAMPLES) {
          // Convert Float32 → Int16 and transfer (zero-copy)
          const pcm = new Int16Array(FRAME_SAMPLES)
          for (let j = 0; j < FRAME_SAMPLES; j++) {
            pcm[j] = Math.max(-32768, Math.min(32767, Math.round(this._outBuf[j] * 32767)))
          }
          this.port.postMessage(pcm.buffer, [pcm.buffer])
          this._outBuf = new Float32Array(FRAME_SAMPLES)
          this._outFill = 0
        }
      }
    }
    return true
  }
}

registerProcessor('audio-capture-processor', AudioCaptureProcessor)
