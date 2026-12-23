import type { WebSocket } from 'ws';
import type { Core } from '../core.ts';
import { errMsg, id, norm } from '../lib/util.ts';
import { langOf, speakable } from './voice.ts';

type Mode = 'ptt' | 'handsfree' | 'wake';
const WAKE = /^\W*(?:h[eéaà][yi]?|hi|hallo|oke|ok)?\W*(?:[jyd][jz]?[aeou]+r?[vfw][iueao]+(?:s+c?h?|ce|sh))\b[\s,.!?:-]*/i;
const STOP = /^(stop|stil|hou op|houd op|genoeg|laat maar|wees stil|zwijg|quiet|shut up|enough|cancel|never mind)( jarvis| maar)?$/;
/** One conversation over one WebSocket: hear, think, talk, and be interruptible all the time. */
export class VoiceSession {
  private k: Core; private ws: WebSocket; private sid = id('vs'); private mode: Mode = 'ptt'; private open = false; private buf: Uint8Array[] = []; private size = 0; private state = 'idle';
  private conv: string | undefined; private run: AbortController | null = null; private awake = 0; private playing = false; private off: () => void; private seq = 0; private turn = 0; private simple: Simple | null = null;
  constructor(k: Core, ws: WebSocket) {
    this.k = k; this.ws = ws; this.off = k.bus.on('voice.stop', () => this.interrupt());
    ws.on('message', (d: Buffer, bin: boolean) => { if (bin) { this.audio(new Uint8Array(d)); return; } let m: any; try { m = JSON.parse(d.toString()); } catch { return; } this.control(m).catch((e) => this.send({ type: 'error', message: errMsg(e) })); });
    ws.on('close', () => { this.off(); this.interrupt(); this.stop(); });
  }
  private send(m: any): void { if (this.ws.readyState === 1) this.ws.send(JSON.stringify(m)); }
  private set(s: string): void { if (s !== this.state) { this.state = s; this.send({ type: 'state', state: s }); } }
  private rest(): void { this.set(this.mode === 'wake' ? (Date.now() < this.awake ? 'listening' : 'wake') : this.mode === 'handsfree' && this.open ? 'listening' : 'idle'); }
  private stop(): void { if (this.open) this.k.voice.closeStream(this.sid); this.open = false; this.simple = null; this.buf = []; this.size = 0; }

  private async control(m: any): Promise<void> {
    const v = this.k.settings.all.voice;
    if (m.type === 'start') {
      if (!v.enabled) throw new Error('Spraak staat uit bij Instellingen.'); this.stop(); this.interrupt(); this.mode = ['ptt', 'handsfree', 'wake'].includes(m.mode) ? m.mode : 'ptt'; if (m.convId) this.conv = String(m.convId);
      if (this.mode === 'ptt') { this.open = true; this.set('listening'); return; }
      if (this.mode === 'wake') { if (!v.wakeWord || !v.wakeConsent) throw new Error('Zet het wekwoord eerst aan bij Spraak en geef toestemming voor de microfoon.'); if (!this.k.voice.wakeReady) throw new Error('Installeer eerst het pakket “Wekwoord” bij Spraak.'); }
      if (this.k.voice.wakeReady) await this.k.voice.openStream(this.sid, this.mode === 'wake', (e) => this.event(e)); else this.simple = new Simple((e) => this.event(e)); this.open = true; this.rest(); return;
    }
    if (m.type === 'end') { const pcm = Buffer.concat(this.buf); if (this.mode !== 'ptt' || !this.open) { this.stop(); this.rest(); return; } this.stop(); await this.heard(pcm, false); return; }
    if (m.type === 'stop') { this.interrupt(); return; } if (m.type === 'close') { this.stop(); this.interrupt(); this.mode = 'ptt'; this.set('idle'); return; }
    if (m.type === 'said') { this.playing = false; if (!this.run) { this.awake = Date.now() + 8000; this.rest(); if (this.mode === 'wake') setTimeout(() => { if (!this.run && !this.playing) this.rest(); }, 8200).unref(); } }
  }
  private audio(b: Uint8Array): void { if (!this.open || b.length & 1) return; if (this.mode === 'ptt') { this.size += b.length; if (this.size < 32000 * 120) this.buf.push(b); return; } if (this.simple) this.simple.push(b); else this.k.voice.feed(this.sid, b); }
  private event(e: any): void {
    if (e.ev === 'error') { this.open = false; this.send({ type: 'error', message: e.error }); this.set('idle'); return; }
    if (e.ev === 'wake') { if (this.run || this.playing) this.interrupt(); this.awake = Date.now() + 8000; this.send({ type: 'wake' }); this.set('listening'); return; }
    if (e.ev === 'speech' && this.playing && this.k.settings.all.voice.bargeIn && (this.mode === 'handsfree' || Date.now() < this.awake)) this.interrupt();
    if (e.ev === 'segment') { if (this.mode === 'wake' && !e.wake && Date.now() > this.awake) return; if (this.run && this.mode !== 'handsfree' && !e.wake) return; void this.heard(Buffer.from(e.pcm), !!e.wake).catch((x) => { this.send({ type: 'error', message: errMsg(x) }); this.rest(); }); }
  }
  private interrupt(): void { const busy = !!this.run || this.playing; this.turn++; this.run?.abort(); this.run = null; this.playing = false; if (busy) { this.send({ type: 'interrupt' }); this.rest(); } }

  private async heard(pcm: Buffer, wake: boolean): Promise<void> {
    if (!this.run) this.set('thinking'); const t = await this.k.voice.transcribe(pcm); let text = t.text.trim(); if (wake || WAKE.test(text)) text = text.replace(WAKE, '').trim();
    if (!text) { if (wake) this.awake = Date.now() + 8000; if (!this.run) this.rest(); return; }
    this.send({ type: 'heard', text, lang: t.lang, provider: t.provider, offline: t.offline }); if (STOP.test(norm(text).trim())) { this.interrupt(); this.awake = 0; this.rest(); return; }
    this.interrupt(); await this.answer(text, t.lang);
  }
  private async answer(text: string, lang: string): Promise<void> {
    const ac = new AbortController(), my = ++this.turn, v = this.k.settings.all.voice, live = (): boolean => my === this.turn; this.run = ac; this.set('thinking'); let pend = '', chain = Promise.resolve(), spoken = 0; const queue: string[] = [];
    const say = (s: string, last: boolean): void => { const x = speakable(s); if (!x && !last) return; chain = chain.then(async () => { if (!live()) return; const seq = ++this.seq; if (!x || !v.speakReplies) { if (last) this.send({ type: 'say', text: '', last: true, seq, empty: true }); return; } spoken++; this.playing = true; this.set('speaking'); if (v.tts === 'browser') { this.send({ type: 'say', text: x, last, seq, browser: true, lang }); return; } try { const a = await this.k.voice.speak(x, { lang: langOf(x, lang) }); if (!live()) return; this.send({ type: 'say', text: x, last, seq, mime: a.type }); if (this.ws.readyState === 1) this.ws.send(a.audio); } catch { if (live()) this.send({ type: 'say', text: x, last, seq, browser: true, lang }); } }); };
    const flush = (): void => { for (;;) { const m = /^([\s\S]{12,}?[.!?…:])(\s+|\n)/.exec(pend) ?? /^([\s\S]{8,}?)(\n{1,})/.exec(pend); if (!m || (/```/.test(pend) && (pend.match(/```/g)!.length & 1))) return; pend = pend.slice(m[0].length); queue.push(m[1]); say(m[1], false); } };
    try {
      const r = await this.k.chat.send({ convId: this.conv, text, voice: true, origin: 'spraak', signal: ac.signal, emit: (e, d) => { if (!live()) return; if (e === 'run.start') this.conv = d.convId; else if (e === 'delta') { this.send({ type: 'delta', text: d.text }); pend += d.text; flush(); } else if (e === 'reset') { pend = ''; this.send({ type: 'reset' }); } else if (e === 'approval' || e === 'approval.done' || e === 'tool.start') this.send({ type: e, ...d }); } });
      if (!live()) return; const rest = spoken || queue.length ? pend : r.text; say(rest, true); this.send({ type: 'final', text: r.text, convId: r.convId, messageId: r.messageId, ok: r.ok }); await chain;
    } finally { if (live()) { this.run = null; if (!this.playing) { this.awake = Date.now() + 8000; this.rest(); } } }
  }
}
/** Cuts speech by loudness when the offline package is not installed. */
class Simple {
  private fn: (e: any) => void; private floor = 0.006; private on = false; private quiet = 0; private loud = 0; private parts: Uint8Array[] = []; private pre: Uint8Array[] = []; private n = 0;
  constructor(fn: (e: any) => void) { this.fn = fn; }
  push(b: Uint8Array): void {
    const v = new DataView(b.buffer, b.byteOffset, b.byteLength), n = b.length >> 1; let s = 0; for (let i = 0; i < n; i++) { const x = v.getInt16(i * 2, true) / 32768; s += x * x; } const rms = Math.sqrt(s / Math.max(1, n)), ms = n / 16, talk = rms > Math.max(0.012, this.floor * 3); if (!talk && !this.on) this.floor = this.floor * 0.97 + rms * 0.03;
    if (!this.on) { this.pre.push(b); if (this.pre.length > 12) this.pre.shift(); this.loud = talk ? this.loud + ms : 0; if (this.loud >= 150) { this.on = true; this.quiet = 0; this.n = 0; this.parts = this.pre.splice(0); this.fn({ ev: 'speech' }); } return; }
    this.parts.push(b); this.n += ms; this.quiet = talk ? 0 : this.quiet + ms; if (this.quiet > 800 || this.n > 30_000) { this.on = false; this.loud = 0; this.fn({ ev: 'silence' }); this.fn({ ev: 'segment', pcm: Buffer.concat(this.parts), wake: false }); this.parts = []; }
  }
}
