import { S, lang, t, toast } from './store.ts';
import { getToken, msg, raw } from './api.ts';

export type VState = 'off' | 'connecting' | 'idle' | 'wake' | 'listening' | 'thinking' | 'speaking';
export type VMode = 'ptt' | 'handsfree' | 'wake';
export const V = { state: 'off' as VState, mode: null as VMode | null, level: 0, heard: '', answer: '' };
const subs = new Set<() => void>(); export const onVoice = (f: () => void): (() => void) => { subs.add(f); return () => { subs.delete(f); }; };
const up = (p: Partial<typeof V>): void => { Object.assign(V, p); for (const f of [...subs]) f(); };

// ---- playback: sentences in order, stopped at once when interrupted -------------------------------------------------------
let ctx: AudioContext | null = null, gain: GainNode | null = null, queue: { audio?: ArrayBuffer; text: string }[] = [], playing: { stop(): void } | null = null, gen = 0, whenDone: (() => void) | null = null;
function audio(): AudioContext { if (!ctx) { ctx = new AudioContext(); gain = ctx.createGain(); gain.connect(ctx.destination); } if (ctx.state === 'suspended') void ctx.resume(); gain!.gain.value = S.settings?.voice?.volume ?? 1; return ctx; }
function browserSay(text: string, l?: string): { done: Promise<void>; stop(): void } {
  if (!('speechSynthesis' in window)) return { done: Promise.resolve(), stop: () => undefined };
  const u = new SpeechSynthesisUtterance(text), want = l || (S.settings?.voice?.language !== 'auto' && S.settings?.voice?.language) || lang(), vs = speechSynthesis.getVoices(), named = vs.find((v) => v.name === S.settings?.voice?.voice); u.lang = want === 'en' ? 'en-GB' : want === 'nl' ? 'nl-NL' : want; const v = named ?? vs.find((x) => x.lang.toLowerCase().startsWith(want)); if (v) u.voice = v; u.rate = S.settings?.voice?.speed ?? 1; u.volume = S.settings?.voice?.volume ?? 1;
  return { done: new Promise((ok) => { u.onend = () => ok(); u.onerror = () => ok(); speechSynthesis.speak(u); }), stop: () => speechSynthesis.cancel() };
}
async function pump(): Promise<void> {
  if (playing || !queue.length) { if (!playing && !queue.length) { const f = whenDone; whenDone = null; f?.(); } return; }
  const q = queue.shift()!, g = gen; let end: Promise<void>;
  if (q.audio) { try { const c = audio(), b = await c.decodeAudioData(q.audio); if (g !== gen) return; const s = c.createBufferSource(); s.buffer = b; s.connect(gain!); end = new Promise((ok) => { s.onended = () => ok(); }); playing = { stop: () => { try { s.stop(); } catch { /* ended */ } } }; s.start(); } catch { const b = browserSay(q.text); playing = b; end = b.done; } } else { const b = browserSay(q.text); playing = b; end = b.done; }
  await end; if (g !== gen) return; playing = null; void pump();
}
function silence(): void { gen++; queue = []; whenDone = null; playing?.stop(); playing = null; }
export function stopSpeaking(): void { silence(); if (ws?.readyState === 1) ws.send('{"type":"stop"}'); if (V.state === 'speaking' && !V.mode) up({ state: 'off' }); }

/** Reads a text aloud with the chosen voice; falls back to the voice of this device. */
export async function say(text: string): Promise<void> {
  silence(); const clean = text.replace(/```[\s\S]*?```/g, '').replace(/[*_#`>|]/g, '').replace(/\[([^\]]+)\]\([^)]+\)/g, '$1').trim(); if (!clean) return; up({ state: 'speaking' }); const g = gen;
  const v = S.settings?.voice; let a: ArrayBuffer | undefined; if (v?.tts !== 'browser') { try { a = await (await raw('POST', '/api/voice/speak', { text: clean.slice(0, 4000), voice: v?.voice || undefined, speed: v?.speed })).arrayBuffer(); } catch { /* the device voice takes over */ } } if (g !== gen) return;
  queue.push({ text: clean, audio: a }); await new Promise<void>((ok) => { whenDone = ok; void pump(); }); if (V.state === 'speaking' && !V.mode) up({ state: 'off' });
}

// ---- microphone -----------------------------------------------------------------------------------------------------------
let ws: WebSocket | null = null, mic: { stream: MediaStream; ctx: AudioContext; node: AudioWorkletNode } | null = null, sending = false, pending: { text: string } | null = null, rec: any = null, onFinal: ((convId: string) => void) | null = null, session = 0;
export function onVoiceFinal(f: ((convId: string) => void) | null): void { onFinal = f; }
export const micPossible = (): boolean => !!navigator.mediaDevices?.getUserMedia;
async function openMic(): Promise<void> {
  if (mic) return; if (!micPossible()) throw new Error(t('De microfoon werkt alleen via https of op deze computer zelf.', 'The microphone only works over https or on this computer itself.'));
  let stream: MediaStream; try { stream = await navigator.mediaDevices.getUserMedia({ audio: { echoCancellation: true, noiseSuppression: true, autoGainControl: true, channelCount: 1 } }); } catch (e) { const n = (e as Error).name; throw new Error(n === 'NotAllowedError' ? t('Geef je browser toegang tot de microfoon.', 'Allow your browser to use the microphone.') : n === 'NotFoundError' ? t('Er is geen microfoon gevonden.', 'No microphone was found.') : msg(e)); }
  const c = new AudioContext(); try { await c.audioWorklet.addModule('mic-worklet.js'); } catch (e) { stream.getTracks().forEach((x) => x.stop()); void c.close(); throw e; }
  const node = new AudioWorkletNode(c, 'jarvis-mic', { numberOfOutputs: 0 }); c.createMediaStreamSource(stream).connect(node); node.port.onmessage = (e) => { const lv = Math.min(1, e.data.level * 7); if (Math.abs(lv - V.level) > 0.03) up({ level: lv }); if (sending && ws?.readyState === 1) ws.send(e.data.pcm); }; mic = { stream, ctx: c, node };
}
function closeMic(): void { if (!mic) return; mic.node.port.postMessage('stop'); mic.stream.getTracks().forEach((x) => x.stop()); void mic.ctx.close(); mic = null; }

function socket(): Promise<WebSocket> {
  if (ws && ws.readyState === 1) return Promise.resolve(ws);
  return new Promise((ok, no) => {
    const s = new WebSocket(`${location.protocol === 'https:' ? 'wss' : 'ws'}://${location.host}/ws/voice?token=${encodeURIComponent(getToken())}`); s.binaryType = 'arraybuffer'; ws = s; const bad = setTimeout(() => { s.close(); no(new Error(t('De spraakverbinding reageert niet.', 'The voice connection does not respond.'))); }, 8000);
    s.onopen = () => { clearTimeout(bad); ok(s); }; s.onerror = () => { clearTimeout(bad); no(new Error(t('De spraakverbinding lukt niet.', 'The voice connection failed.'))); };
    s.onclose = () => { if (ws === s) { ws = null; if (V.mode) { toast(t('De spraakverbinding is verbroken.', 'The voice connection was lost.'), 'error'); stopVoice(); } } };
    s.onmessage = (e) => {
      if (typeof e.data !== 'string') { queue.push({ text: pending?.text ?? '', audio: e.data }); pending = null; void pump(); return; }
      const m = JSON.parse(e.data);
      if (m.type === 'state') { if (m.state === 'idle' && V.mode === 'ptt' && !queue.length && !playing) { stopVoice(); return; } if (V.mode) up({ state: m.state }); if (m.state === 'listening') up({ answer: '' }); }
      else if (m.type === 'wake') { chime(); up({ state: 'listening', heard: '', answer: '' }); } else if (m.type === 'heard') up({ heard: m.text }); else if (m.type === 'delta') up({ answer: V.answer + m.text });
      else if (m.type === 'say') { if (m.text) { if (m.browser) { queue.push({ text: m.text }); void pump(); } else pending = { text: m.text }; } if (m.last) { const f = (): void => { if (ws?.readyState === 1) ws.send('{"type":"said"}'); if (V.mode === 'ptt') stopVoice(); }; whenDone = f; if (!m.text || m.browser) void pump(); } }
      else if (m.type === 'interrupt') silence(); else if (m.type === 'final') { up({ answer: m.text }); if (m.convId) onFinal?.(m.convId); if (V.mode === 'ptt' && !S.settings?.voice?.speakReplies) stopVoice(); } else if (m.type === 'error') { toast(m.message, 'error'); if (V.mode === 'ptt') stopVoice(); }
    };
  });
}
function chime(): void { try { const c = audio(), o = c.createOscillator(), g = c.createGain(); o.frequency.setValueAtTime(660, c.currentTime); o.frequency.exponentialRampToValueAtTime(990, c.currentTime + 0.12); g.gain.setValueAtTime(0.12, c.currentTime); g.gain.exponentialRampToValueAtTime(0.001, c.currentTime + 0.22); o.connect(g).connect(gain!); o.start(); o.stop(c.currentTime + 0.23); } catch { /* no sound */ } }

/** Starts listening. Audio leaves the microphone only between this call and stopVoice(). */
export async function startVoice(mode: VMode, convId?: string): Promise<void> {
  silence(); const n = ++session; audio(); up({ state: 'connecting', mode, heard: '', answer: '', level: 0 });
  try { await openMic(); const s = await socket(); if (n !== session) return; s.send(JSON.stringify({ type: 'start', mode, convId })); sending = true; up({ state: mode === 'wake' ? 'wake' : 'listening' }); } catch (e) { if (n === session) stopVoice(); toast(msg(e), 'error'); }
}
/** Push-to-talk released: the server now recognises and answers. */
export function endTalk(): void { if (V.state === 'connecting') { stopVoice(); return; } if (V.mode !== 'ptt' || V.state !== 'listening') return; sending = false; closeMic(); up({ state: 'thinking', level: 0 }); if (ws?.readyState === 1) ws.send('{"type":"end"}'); }
export function stopVoice(): void { session++; sending = false; silence(); closeMic(); rec?.abort?.(); rec = null; const s = ws; ws = null; if (s) { if (s.readyState === 1) s.send('{"type":"stop"}'); s.close(); } up({ state: 'off', mode: null, level: 0 }); }

// ---- recognition by the browser, for when the server has none -------------------------------------------------------------
const SR = (): any => (window as any).SpeechRecognition ?? (window as any).webkitSpeechRecognition;
export const browserStt = (): boolean => !!SR();
export function listenOnce(): Promise<string> {
  const C = SR(); if (!C) return Promise.reject(new Error(t('Deze browser kan geen spraak herkennen. Installeer het spraakpakket bij Spraak.', 'This browser cannot recognise speech. Install the speech pack under Voice.')));
  silence(); return new Promise((ok, no) => { rec = new C(); const l = S.settings?.voice?.language; rec.lang = { nl: 'nl-NL', en: 'en-GB', de: 'de-DE', fr: 'fr-FR', es: 'es-ES' }[l as string] ?? (lang() === 'en' ? 'en-GB' : 'nl-NL'); rec.interimResults = true; let text = '', err = ''; rec.onresult = (e: any) => { text = [...e.results].map((r: any) => r[0].transcript).join(' '); up({ heard: text }); }; rec.onerror = (e: any) => { err = e.error; }; rec.onend = () => { rec = null; up({ state: 'off', mode: null }); if (err && err !== 'no-speech' && err !== 'aborted') no(new Error(err === 'not-allowed' ? t('Geef je browser toegang tot de microfoon.', 'Allow your browser to use the microphone.') : t('Spraakherkenning van de browser werkt nu niet.', 'Browser speech recognition does not work right now.'))); else ok(text.trim()); }; up({ state: 'listening', mode: 'ptt', heard: '', answer: '' }); rec.start(); });
}
export function endListen(): void { rec?.stop?.(); }
