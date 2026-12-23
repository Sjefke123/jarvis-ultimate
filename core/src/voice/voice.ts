import { fork, type ChildProcess } from 'node:child_process';
import { createHash } from 'node:crypto';
import { createWriteStream, existsSync, mkdirSync, readdirSync, renameSync, rmSync, writeFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import os from 'node:os';
import type { Core } from '../core.ts';
import { HttpError } from '../lib/http.ts';
import { errMsg } from '../lib/util.ts';
import { cleanEnv, exec } from '../tools/computer.ts';
import { KEYWORDS } from './keywords.ts';

const BASE = 'https://github.com/k2-fsa/sherpa-onnx/releases/download';
interface Pack { id: string; name: string; kind: 'wake' | 'stt' | 'tts'; lang: string; mb: number; files: { url: string; sha256: string }[]; dir: string; note: string }
const tts = (v: string, name: string, lang: string, sha256: string): Pack => ({ id: `tts-${v}`, name, kind: 'tts', lang, mb: 64, dir: `vits-piper-${v}`, files: [{ url: `tts-models/vits-piper-${v}.tar.bz2`, sha256 }], note: 'Natuurlijke stem, werkt zonder internet.' });
export const PACKS: Pack[] = [
  { id: 'wake', name: 'Wekwoord “Hey JARVIS” en stiltedetectie', kind: 'wake', lang: 'nl, en', mb: 18, dir: 'sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01', files: [{ url: 'kws-models/sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01.tar.bz2', sha256: 'f170013b4716e41b62b9bfd809687c207cef798ef9bc6534d524e17af9b6561a' }, { url: 'asr-models/silero_vad.onnx', sha256: '9e2449e1087496d8d4caba907f23e0bd3f78d91fa552479bb9c23ac09cbb1fd6' }], note: 'Luistert op deze computer; er gaat geen geluid naar internet.' },
  { id: 'stt-tiny', name: 'Whisper tiny (snelst)', kind: 'stt', lang: 'nl, en, de, fr, es en meer', mb: 111, dir: 'sherpa-onnx-whisper-tiny', files: [{ url: 'asr-models/sherpa-onnx-whisper-tiny.tar.bz2', sha256: 'c46116994e539aa165266d96b325252728429c12535eb9d8b6a2b10f129e66b1' }], note: 'Voor trage computers. Maakt meer fouten in het Nederlands.' },
  { id: 'stt-base', name: 'Whisper base', kind: 'stt', lang: 'nl, en, de, fr, es en meer', mb: 198, dir: 'sherpa-onnx-whisper-base', files: [{ url: 'asr-models/sherpa-onnx-whisper-base.tar.bz2', sha256: '911b2083efd7c0dca2ac3b358b75222660dc09fb716d64fbfc417ba6c99ff3de' }], note: 'Voor computers met weinig geheugen. Maakt in het Nederlands vaker fouten.' },
  { id: 'stt-parakeet', name: 'Parakeet v3 (aanbevolen)', kind: 'stt', lang: '25 Europese talen', mb: 466, dir: 'sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8', files: [{ url: 'asr-models/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8.tar.bz2', sha256: 'a2bc508667e1016024d4a335627c1f3d866a0b9e70a2279fed299b18e756e3d1' }], note: 'Verstaat Nederlands het best en is snel. Vraagt ongeveer 1,5 GB geheugen.' },
  tts('nl_NL-ronnie-medium', 'Ronnie (Nederlands)', 'nl', 'd2cc688abf46054eba1d47b3b1406c742ccf66732cd47998a3ee727c1b96c09f'),
  tts('nl_NL-pim-medium', 'Pim (Nederlands)', 'nl', 'e78ed301bf6fc66561a04c110754cd6928d772630a3b80b09a83f89410130171'), tts('nl_BE-nathalie-medium', 'Nathalie (Vlaams)', 'nl', 'c7484313abea395243e872196bc75181c07aad8120b8a61e0f6f4b3863b6a7c8'),
  tts('en_GB-alan-medium', 'Alan (Brits Engels)', 'en', 'a48d4017da0f77668b27bed63fe6e04dd64c6397e1fadad4f460efb0ef7c9012'),
];
export function wav(pcm: Uint8Array, rate: number): Buffer { const h = Buffer.alloc(44); h.write('RIFF', 0); h.writeUInt32LE(36 + pcm.length, 4); h.write('WAVEfmt ', 8); h.writeUInt32LE(16, 16); h.writeUInt16LE(1, 20); h.writeUInt16LE(1, 22); h.writeUInt32LE(rate, 24); h.writeUInt32LE(rate * 2, 28); h.writeUInt16LE(2, 32); h.writeUInt16LE(16, 34); h.write('data', 36); h.writeUInt32LE(pcm.length, 40); return Buffer.concat([h, pcm]); }
/** Any PCM16 or float WAV to 16 kHz mono PCM16. */
export function unwav(b: Buffer): Buffer {
  if (b.toString('latin1', 0, 4) !== 'RIFF' || b.toString('latin1', 8, 12) !== 'WAVE') throw new HttpError(415, 'Stuur een WAV-bestand.'); let p = 12, fmt = 1, ch = 1, rate = 16000, bits = 16, data: Buffer | null = null;
  while (p + 8 <= b.length) { const id = b.toString('latin1', p, p + 4), n = b.readUInt32LE(p + 4), s = p + 8; if (id === 'fmt ') { fmt = b.readUInt16LE(s); ch = b.readUInt16LE(s + 2); rate = b.readUInt32LE(s + 4); bits = b.readUInt16LE(s + 14); } if (id === 'data') { data = b.subarray(s, Math.min(b.length, s + n)); break; } p = s + n + (n & 1); }
  if (!data || !ch || ch > 8 || rate < 4000 || rate > 192000 || !((fmt === 1 && bits === 16) || (fmt === 3 && bits === 32) || (fmt === 0xfffe && bits === 16))) throw new HttpError(415, 'Dit WAV-formaat wordt niet ondersteund.'); const w = bits / 8, n = Math.floor(data.length / w / ch), at = (i: number): number => { let x = 0; for (let c = 0; c < ch; c++) x += bits === 16 ? data!.readInt16LE((i * ch + c) * 2) / 32768 : data!.readFloatLE((i * ch + c) * 4); return x / ch; };
  const m = Math.floor((n * 16000) / rate), o = Buffer.alloc(m * 2); for (let i = 0; i < m; i++) { const q = (i * rate) / 16000, j = Math.floor(q), t = q - j, v = at(j) * (1 - t) + (j + 1 < n ? at(j + 1) : 0) * t; o.writeInt16LE(Math.max(-32768, Math.min(32767, Math.round(v * 32767))), i * 2); } return o;
}
/** Text as it should sound: no markdown, code, links or emoji. */
export function speakable(t: string): string { return t.replace(/```[\s\S]*?(```|$)/g, ' ').replace(/!?\[([^\]]*)\]\([^)]*\)/g, '$1').replace(/https?:\/\/\S+/g, ' link ').replace(/^\s*[|].*$/gm, ' ').replace(/^\s*(#{1,6}|[-*+]|>)\s+/gm, '').replace(/[*_`~#|]/g, '').replace(/[\p{Extended_Pictographic}\u{FE0F}\u{200D}]/gu, '').replace(/(\d)\s*°C/g, '$1 graden').replace(/(\d)\s*%/g, '$1 procent').replace(/\s+/g, ' ').trim(); }
export function langOf(t: string, fallback: string): string { const w = ` ${t.toLowerCase().replace(/[^\p{L}\s]/gu, ' ')} `, n = (r: RegExp): number => (w.match(r) ?? []).length, nl = n(/(?<=\s)(de|het|een|ik|je|jij|niet|en|van|dat|wat|hoe|voor|met|zijn|op|maar|ook|naar|er|uur|graden|nu|geen)(?=\s)/g), en = n(/(?<=\s)(the|a|an|you|is|and|of|to|what|how|for|with|are|it|not|but|also|there|now|no|your|my)(?=\s)/g); return nl === en ? fallback : nl > en ? 'nl' : 'en'; }

export class Voice {
  private k: Core; private dir: string; private proc: ChildProcess | null = null; private n = 0; private wait = new Map<number, { ok(v: any): void; no(e: Error): void }>(); private sinks = new Map<string, (e: any) => void>(); private ready: Promise<void> | null = null; private crashes: number[] = [];
  constructor(k: Core) { this.k = k; this.dir = join(k.dataDir, 'voice'); k.bus.on('settings.changed', (e) => { if (e.data.keys?.some((x: string) => x === 'voice.sttPack')) this.reload(); }); }
  private at(p: Pack): string { return join(this.dir, p.id); }
  installed(p: Pack | string): boolean { const x = typeof p === 'string' ? PACKS.find((y) => y.id === p)! : p; return existsSync(join(this.at(x), 'OK')); }
  private engine(): boolean { try { import.meta.resolve('sherpa-onnx-node'); return true; } catch { return false; } }
  get wakeReady(): boolean { return this.engine() && this.installed('wake'); }
  get sttReady(): boolean { return this.engine() && PACKS.some((p) => p.kind === 'stt' && this.installed(p)); }
  voices(): { id: string; name: string; lang: string; offline: boolean }[] { return this.engine() ? PACKS.filter((p) => p.kind === 'tts' && this.installed(p)).map((p) => ({ id: p.id, name: p.name, lang: p.lang, offline: true })) : []; }
  async status(): Promise<any> { const online = this.k.ai.speechProviders().length > 0; return { offline: { engine: this.engine(), stt: this.sttReady, tts: this.voices().length > 0, wake: this.wakeReady }, packs: PACKS.map((p) => ({ id: p.id, name: p.name, kind: p.kind, lang: p.lang, size: p.mb * 1048576, note: p.note, installed: this.installed(p) })), voices: this.voices(), online: { stt: online, tts: online } }; }
  install(pid: string): { task: string } {
    const p = PACKS.find((x) => x.id === pid); if (!p) throw new HttpError(404, 'Dit spraakpakket bestaat niet.'); if (!this.engine()) throw new HttpError(409, 'De offline spraakmodule is niet geïnstalleerd in deze versie.');
    return { task: this.k.tasks.start({ title: `Spraakpakket: ${p.name}`, kind: 'download' }, async (h) => {
      const tmp = join(this.dir, `.${p.id}`), to = this.at(p); rmSync(tmp, { recursive: true, force: true }); mkdirSync(tmp, { recursive: true });
      try {
        for (const [i, f] of p.files.entries()) {
          h.step(`Downloaden (${i + 1}/${p.files.length})`); const r = await fetch(`${process.env.JARVIS_VOICE_URL || BASE}/${f.url}`, { signal: h.signal }); if (!r.ok || !r.body) throw new Error(`Downloaden mislukt (${r.status}).`); const total = Number(r.headers.get('content-length')) || p.mb * 1048576, file = join(tmp, f.url.split('/').at(-1)!), w = createWriteStream(file), sum = createHash('sha256'); let done = 0; for await (const c of r.body as any) { sum.update(c); if (!w.write(c)) await new Promise<void>((ok) => w.once('drain', () => ok())); done += c.length; h.progress(Math.min(0.9, (done / total) * 0.9)); } await new Promise<void>((ok, no) => w.end((e?: Error | null) => (e ? no(e) : ok())));
          if (sum.digest('hex') !== f.sha256) throw new Error('Het controlegetal klopt niet. Het pakket is niet geïnstalleerd.'); if (file.endsWith('.bz2')) { h.step('Uitpakken'); const x = await exec('tar', ['-xjf', file, '-C', tmp], { timeoutMs: 300_000 }); if (x.code !== 0) throw new Error(`Uitpakken mislukt: ${x.stderr.slice(0, 200)}${/bzip2/.test(x.stderr) ? ' Installeer bzip2.' : ''}`); rmSync(file, { force: true }); }
        }
        writeFileSync(join(tmp, 'OK'), ''); rmSync(to, { recursive: true, force: true }); renameSync(tmp, to); this.reload(); this.k.bus.emit('voice.changed', { id: p.id }); return { tekst: `${p.name} is geïnstalleerd.` };
      } finally { rmSync(tmp, { recursive: true, force: true }); }
    }).id };
  }
  remove(pid: string): void { const p = PACKS.find((x) => x.id === pid); if (!p) throw new HttpError(404, 'Dit spraakpakket bestaat niet.'); this.reload(); rmSync(this.at(p), { recursive: true, force: true }); this.k.bus.emit('voice.changed', { id: pid }); }

  private paths(): any {
    const sub = (p: Pack): string => join(this.at(p), p.dir), hit = (d: string, r: RegExp): string => join(d, readdirSync(d).find((f) => r.test(f)) ?? ''), out: any = { threads: Math.max(1, Math.min(4, Math.floor(os.cpus().length / 2))), tts: {} };
    const w = PACKS[0]; if (this.installed(w)) { const d = sub(w), e = (x: string): string => hit(d, new RegExp(`^${x}.*int8\\.onnx$`)); out.vad = join(this.at(w), 'silero_vad.onnx'); out.kws = { encoder: e('encoder'), decoder: e('decoder'), joiner: e('joiner'), tokens: join(d, 'tokens.txt'), keywords: join(this.at(w), 'keywords.txt'), list: KEYWORDS }; }
    const want = this.k.settings.all.voice.sttPack, s = PACKS.find((p) => p.id === want && this.installed(p)) ?? ['stt-parakeet', 'stt-base', 'stt-tiny'].map((x) => PACKS.find((p) => p.id === x)!).find((p) => this.installed(p)); if (s) { const d = sub(s); out.stt = { type: s.id === 'stt-parakeet' ? 'nemo' : 'whisper', encoder: hit(d, /encoder\.int8\.onnx$/), decoder: hit(d, /decoder\.int8\.onnx$/), joiner: hit(d, /joiner\.int8\.onnx$/), tokens: hit(d, /tokens\.txt$/) }; }
    for (const p of PACKS) if (p.kind === 'tts' && this.installed(p)) { const d = sub(p); out.tts[p.id] = { model: hit(d, /\.onnx$/), tokens: join(d, 'tokens.txt'), data: join(d, 'espeak-ng-data') }; } return out;
  }
  private start(): Promise<void> {
    if (this.ready) return this.ready; this.crashes = this.crashes.filter((t) => Date.now() - t < 600_000); if (this.crashes.length >= 3) return Promise.reject(new Error('De offline spraakmodule is drie keer gestopt en blijft nu tien minuten uit.'));
    const built = join(dirname(fileURLToPath(import.meta.url)), 'voice-worker.mjs'), file = existsSync(built) ? built : fileURLToPath(new URL('./child.ts', import.meta.url)), p = fork(file, [], { env: cleanEnv({ ELECTRON_RUN_AS_NODE: '1' }), serialization: 'advanced', execArgv: [], stdio: ['ignore', 'ignore', 'ignore', 'ipc'] }); this.proc = p;
    p.on('message', (m: any) => { if (m.sid) { this.sinks.get(m.sid)?.(m); return; } const w = this.wait.get(m.id); if (!w) return; this.wait.delete(m.id); if (m.ok) w.ok(m.value); else w.no(new Error(m.error)); });
    p.on('exit', (code) => { if (this.proc !== p) return; this.proc = null; this.ready = null; this.crashes.push(Date.now()); this.k.log.warn(`Spraakmodule gestopt (${code})`); for (const w of this.wait.values()) w.no(new Error('De spraakmodule is gestopt.')); this.wait.clear(); for (const f of this.sinks.values()) f({ ev: 'error', error: 'De spraakmodule is gestopt.' }); this.sinks.clear(); }); p.on('error', () => undefined);
    return (this.ready = this.rpc('init', { paths: this.paths() }).then(() => undefined));
  }
  private rpc(op: string, a: any): Promise<any> { return new Promise((ok, no) => { const n = ++this.n; this.wait.set(n, { ok, no }); this.proc!.send({ id: n, op, ...a }, (e) => { if (e && this.wait.delete(n)) no(e); }); }); }
  private async call(op: string, a: any): Promise<any> { await this.start(); return this.rpc(op, a); }
  reload(): void { const p = this.proc; this.proc = null; this.ready = null; for (const w of this.wait.values()) w.no(new Error('De spraakmodule start opnieuw.')); this.wait.clear(); for (const f of this.sinks.values()) f({ ev: 'error', error: 'De spraakmodule start opnieuw.' }); this.sinks.clear(); if (p?.pid) p.kill(); }
  async openStream(sid: string, wake: boolean, sink: (e: any) => void): Promise<void> { await this.call('open', { sid, wake, threshold: Math.max(0.03, Math.round((0.18 - 0.2 * this.k.settings.all.voice.wakeSensitivity) * 100) / 100) }); this.sinks.set(sid, sink); }
  feed(sid: string, pcm: Uint8Array): void { this.proc?.send({ op: 'audio', sid, pcm }); }
  closeStream(sid: string): void { if (this.sinks.delete(sid)) void this.call('close', { sid }).catch(() => undefined); }

  /** Offline first when chosen or when nothing may leave the computer; otherwise the best that works, with the other as backup. */
  async transcribe(pcm: Buffer, lang?: string): Promise<{ text: string; lang: string; provider: string; offline: boolean }> {
    const v = this.k.settings.all.voice, l = lang || v.language, main = this.k.settings.all.general.language, order = this.order(v.stt, this.sttReady), errs: string[] = []; if (pcm.length < 3200) return { text: '', lang: main, provider: '', offline: true };
    for (const o of order) { try { if (o === 'offline') { const r = await this.call('hear', { pcm, lang: l, allowed: [...new Set([main, 'nl', 'en'])] }); return { text: junk(r.text), lang: ['nl', 'en', 'de', 'fr', 'es'].includes(r.lang) ? r.lang : langOf(r.text, main), provider: 'Deze computer', offline: true }; } const r = await this.k.ai.transcribe(wav(pcm, 16000), l === 'auto' ? undefined : l); return { text: junk(r.text), lang: langOf(r.text, main), provider: r.provider, offline: false }; } catch (e) { errs.push(errMsg(e)); } }
    throw new HttpError(503, errs[0] ?? 'Er is geen spraakherkenning. Installeer bij Spraak een pakket of voeg een aanbieder met spraak toe.', 'no_stt');
  }
  async speak(text: string, o: { voice?: string; speed?: number; lang?: string } = {}): Promise<{ audio: Buffer; type: string; provider: string }> {
    const v = this.k.settings.all.voice, t = speakable(text).slice(0, 4000), have = this.voices(), errs: string[] = []; if (!t) throw new HttpError(400, 'Er is niets om voor te lezen.');
    const lang = o.lang || langOf(t, this.k.settings.all.general.language), pref = o.voice || v.voice, voice = have.find((x) => x.id === pref && (o.voice || x.lang === lang)) ?? have.find((x) => x.lang === lang);
    for (const s of this.order(v.tts, !!voice)) { try { if (s === 'offline') { const r = await this.call('say', { text: t, voice: voice!.id, speed: o.speed ?? v.speed }); return { audio: wav(r.pcm, r.rate), type: 'audio/wav', provider: voice!.name }; } return await this.k.ai.speak(t, /^tts-/.test(pref) ? '' : pref, o.speed ?? v.speed); } catch (e) { errs.push(errMsg(e)); } }
    throw new HttpError(503, errs[0] ?? 'Er is geen stem geïnstalleerd.', 'no_tts');
  }
  private order(mode: string, offline: boolean): ('offline' | 'online')[] { const lo = this.k.settings.all.ai.mode === 'local-only', a: ('offline' | 'online')[] = mode === 'online' ? ['online', 'offline'] : mode === 'offline' ? ['offline'] : mode === 'browser' ? [] : ['offline', 'online']; return a.filter((x) => (x === 'offline' ? offline : !lo)); }
  close(): void { const p = this.proc; this.proc = null; this.ready = null; if (p?.pid) p.kill(); }
}
/** Whisper invents these when there is no speech. */
function junk(t: string): string { const x = t.replace(/\[[^\]]*\]|\([^)]*\)|♪/g, '').trim(); return /^(ondertitel(s|ing|d)?\b.*|bedankt voor het kijken.*|thank(s| you) for watching.*|tv gelderland.*|amara\.org.*|[.\s…!?-]*)$/i.test(x) ? '' : x; }
