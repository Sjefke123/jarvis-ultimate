// Turns microphone audio into 16 kHz mono PCM16 blocks of 40 ms and reports the level.
class Mic extends AudioWorkletProcessor {
  constructor() { super(); this.step = sampleRate / 16000; this.pos = 0; this.prev = 0; this.out = new Int16Array(640); this.n = 0; this.sum = 0; this.live = true; this.port.onmessage = (e) => { if (e.data === 'stop') this.live = false; }; }
  process(inputs) {
    const x = inputs[0]?.[0]; if (!x) return this.live;
    // Linear resampling; `pos` is the read position relative to this block, -1 being the last sample of the previous one.
    for (; this.pos < x.length; this.pos += this.step) {
      const i = Math.floor(this.pos), a = i === 0 ? this.prev : x[i - 1], v = a + (x[i] - a) * (this.pos - i), s = Math.max(-1, Math.min(1, v));
      this.sum += s * s; this.out[this.n++] = s < 0 ? s * 32768 : s * 32767;
      if (this.n === this.out.length) { const b = this.out.slice().buffer; this.port.postMessage({ pcm: b, level: Math.sqrt(this.sum / this.n) }, [b]); this.n = 0; this.sum = 0; }
    }
    this.pos -= x.length; this.prev = x[x.length - 1]; return this.live;
  }
}
registerProcessor('jarvis-mic', Mic);
