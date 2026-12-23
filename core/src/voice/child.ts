import { createRequire } from 'node:module';
import { writeFileSync } from 'node:fs';

/** Runs in its own process: a crash in native speech code can never take JARVIS down. Audio only lives in memory. */
const need = createRequire(import.meta.url); let s: any; const tts = new Map<string, any>(), stt = new Map<string, any>(); let paths: any = {}, kws: any = null, kwsAt = -1;
interface Stream { vad: any; kw: any; rest: Float32Array; talking: boolean; wake: boolean }
const streams = new Map<string, Stream>(); const out = (m: any): void => { process.send?.(m); };
const f32 = (b: Uint8Array): Float32Array => { const v = new DataView(b.buffer, b.byteOffset, b.byteLength), o = new Float32Array(b.byteLength >> 1); for (let i = 0; i < o.length; i++) o[i] = v.getInt16(i * 2, true) / 32768; return o; };
const pcm = (a: Float32Array): Uint8Array => { const b = Buffer.alloc(a.length * 2); for (let i = 0; i < a.length; i++) b.writeInt16LE(Math.max(-32768, Math.min(32767, Math.round(a[i] * 32767))), i * 2); return b; };
const feat = { sampleRate: 16000, featureDim: 80 };
function recognizer(lang: string): any {
  const c = paths.stt; if (!c) throw new Error('Er is geen offline spraakherkenning geïnstalleerd.'); const k = c.type === 'whisper' ? lang : ''; let r = stt.get(k); if (r) return r;
  const m = c.type === 'whisper' ? { whisper: { encoder: c.encoder, decoder: c.decoder, language: k, task: 'transcribe', tailPaddings: -1 }, tokens: c.tokens } : { transducer: { encoder: c.encoder, decoder: c.decoder, joiner: c.joiner }, tokens: c.tokens, modelType: 'nemo_transducer' };
  if (stt.size > 1) stt.clear(); r = new s.OfflineRecognizer({ featConfig: feat, modelConfig: { ...m, numThreads: paths.threads, provider: 'cpu' } }); stt.set(k, r); return r;
}
function hear(a: Float32Array, lang: string, allowed: string[]): { text: string; lang: string } {
  const once = (l: string): { text: string; lang: string } => { const r = recognizer(l), st = r.createStream(); st.acceptWaveform({ samples: a, sampleRate: 16000 }); r.decode(st); const x = r.getResult(st); return { text: String(x.text ?? '').trim(), lang: String(x.lang || l).replace(/[<|>]/g, '') }; };
  let r = once(lang === 'auto' ? '' : lang); if (lang === 'auto' && paths.stt.type === 'whisper' && r.lang && !allowed.includes(r.lang)) r = once(allowed[0]); return r;
}
const ops: Record<string, (m: any) => any> = {
  init: (m) => { s = need('sherpa-onnx-node'); paths = m.paths; stt.clear(); tts.clear(); kws = null; return { version: s.version ?? '' }; },
  hear: (m) => hear(f32(m.pcm), m.lang, m.allowed),
  say: (m) => { let t = tts.get(m.voice); const c = paths.tts[m.voice]; if (!c) throw new Error('Deze stem is niet geïnstalleerd.'); if (!t) { if (tts.size > 1) tts.clear(); t = new s.OfflineTts({ model: { vits: { model: c.model, tokens: c.tokens, dataDir: c.data }, numThreads: paths.threads, provider: 'cpu' }, maxNumSentences: 1 }); tts.set(m.voice, t); } const g = t.generate({ text: m.text, sid: 0, speed: m.speed, enableExternalBuffer: false }); return { pcm: pcm(g.samples), rate: g.sampleRate }; },
  open: (m) => {
    if (m.wake) { if (!paths.kws) throw new Error('Het wekwoord is niet geïnstalleerd.'); if (!kws || kwsAt !== m.threshold) { writeFileSync(paths.kws.keywords, paths.kws.list.map((k: string) => `${k} @JARVIS`).join('\n') + '\n'); kws = new s.KeywordSpotter({ featConfig: feat, modelConfig: { transducer: { encoder: paths.kws.encoder, decoder: paths.kws.decoder, joiner: paths.kws.joiner }, tokens: paths.kws.tokens, numThreads: 1, provider: 'cpu' }, keywordsFile: paths.kws.keywords, keywordsScore: 2.5, keywordsThreshold: m.threshold }); kwsAt = m.threshold; } }
    streams.set(m.sid, { vad: new s.Vad({ sileroVad: { model: paths.vad, threshold: 0.5, minSpeechDuration: 0.2, minSilenceDuration: 0.7, windowSize: 512, maxSpeechDuration: 30 }, sampleRate: 16000, numThreads: 1 }, 60), kw: m.wake ? kws.createStream() : null, rest: new Float32Array(0), talking: false, wake: false }); return {};
  },
  close: (m) => { streams.delete(m.sid); return {}; },
};
function audio(sid: string, b: Uint8Array): void {
  const st = streams.get(sid); if (!st) return; const a = f32(b);
  if (st.kw) { st.kw.acceptWaveform({ samples: a, sampleRate: 16000 }); while (kws.isReady(st.kw)) { kws.decode(st.kw); if (kws.getResult(st.kw).keyword) { kws.reset(st.kw); st.wake = true; out({ sid, ev: 'wake' }); } } }
  const all = new Float32Array(st.rest.length + a.length); all.set(st.rest); all.set(a, st.rest.length); let i = 0; for (; i + 512 <= all.length; i += 512) st.vad.acceptWaveform(all.subarray(i, i + 512).slice()); st.rest = all.slice(i);
  const now = st.vad.isDetected(); if (now !== st.talking) { st.talking = now; out({ sid, ev: now ? 'speech' : 'silence' }); }
  while (!st.vad.isEmpty()) { const g = st.vad.front(false); st.vad.pop(); out({ sid, ev: 'segment', pcm: pcm(g.samples), wake: st.wake }); st.wake = false; }
}
process.on('message', (m: any) => { if (m.op === 'audio') { try { audio(m.sid, m.pcm); } catch (e) { out({ sid: m.sid, ev: 'error', error: String((e as Error).message) }); } return; } try { out({ id: m.id, ok: true, value: ops[m.op](m) }); } catch (e) { out({ id: m.id, ok: false, error: String((e as Error).message ?? e) }); } });
process.on('disconnect', () => process.exit(0));
