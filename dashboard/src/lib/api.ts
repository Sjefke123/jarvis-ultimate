import { useEffect, useRef, useState } from 'preact/hooks';
import { S, lang, set, t, toast } from './store.ts';

let token = ''; try { token = localStorage.getItem('jarvis.token') ?? ''; } catch { /* private mode */ }
export const getToken = (): string => token;
export function setToken(v: string): void { token = v; try { if (v) localStorage.setItem('jarvis.token', v); else localStorage.removeItem('jarvis.token'); } catch { /* stays in memory */ } }
export class ApiError extends Error { status: number; code: string; constructor(m: string, status: number, code = '') { super(m); this.status = status; this.code = code; } }

export async function raw(method: string, path: string, body?: unknown, o: { headers?: Record<string, string>; signal?: AbortSignal } = {}): Promise<Response> {
  const bin = body instanceof Blob || body instanceof ArrayBuffer, h: Record<string, string> = { ...(token ? { authorization: `Bearer ${token}` } : {}), ...(body !== undefined && !bin ? { 'content-type': 'application/json' } : {}), ...o.headers };
  let r: Response; try { r = await fetch(path, { method, headers: h, body: body === undefined ? undefined : bin ? (body as BodyInit) : JSON.stringify(body), signal: o.signal }); } catch (e) { if ((e as Error).name === 'AbortError') throw e; throw new ApiError(t('JARVIS is niet bereikbaar. Draait hij nog?', 'JARVIS cannot be reached. Is it still running?'), 0, 'offline'); }
  if (r.ok) return r; let m = '', code = ''; try { const j = await r.json(); m = j.error; code = j.code ?? ''; } catch { /* no json */ }
  if (r.status === 401 && token && !/\/(login|password|pair)/.test(path)) { setToken(''); set({ phase: 'login' }); }
  throw new ApiError(m || `${t('Er ging iets mis', 'Something went wrong')} (${r.status})`, r.status, code);
}
const j = async (m: string, p: string, b?: unknown): Promise<any> => { const r = await raw(m, p, b), x = await r.text(); return x ? JSON.parse(x) : null; };
export const api = { get: (p: string) => j('GET', p), post: (p: string, b: unknown = {}) => j('POST', p, b), put: (p: string, b: unknown) => j('PUT', p, b), patch: (p: string, b: unknown) => j('PATCH', p, b), del: (p: string) => j('DELETE', p) };
export const list = (x: any, k = 'items'): any[] => (Array.isArray(x) ? x : Array.isArray(x?.[k]) ? x[k] : []);
export const msg = (e: unknown): string => (e instanceof Error ? e.message : String(e));
/** Runs an action and shows the outcome; returns undefined when it failed. */
export async function act<T>(fn: () => Promise<T>, ok?: string | ((r: T) => string)): Promise<T | undefined> { try { const r = await fn(); if (ok) toast(typeof ok === 'function' ? ok(r) : ok); return r; } catch (e) { toast(msg(e), 'error'); return undefined; } }

export async function download(path: string, name: string, method = 'GET', body?: unknown): Promise<void> { const b = await (await raw(method, path, body)).blob(), u = URL.createObjectURL(b), a = document.createElement('a'); a.href = u; a.download = name; a.click(); setTimeout(() => URL.revokeObjectURL(u), 10_000); }
export function saveText(text: string, name: string, type = 'application/json'): void { const u = URL.createObjectURL(new Blob([text], { type })), a = document.createElement('a'); a.href = u; a.download = name; a.click(); setTimeout(() => URL.revokeObjectURL(u), 10_000); }

// ---- live events ---------------------------------------------------------------------------------------------------------
type Handler = (name: string, data: any) => void; const handlers = new Set<Handler>();
export const onEvent = (f: Handler): (() => void) => { handlers.add(f); return () => { handlers.delete(f); }; };
let ws: WebSocket | null = null, wait = 800, timer: ReturnType<typeof setTimeout> | undefined;
export function connect(): void {
  clearTimeout(timer); if (!token || (ws && ws.readyState <= 1)) return; const s = new WebSocket(`${location.protocol === 'https:' ? 'wss' : 'ws'}://${location.host}/ws`); ws = s; let was = false;
  s.onopen = () => s.send(JSON.stringify({ type: 'hello', token }));
  s.onmessage = (e) => { let m: any; try { m = JSON.parse(e.data); } catch { return; } if (m.type === 'ready') { was = S.online; wait = 800; set({ online: true }); if (!was) for (const h of handlers) h('connected', {}); } else if (m.type === 'event') for (const h of [...handlers]) h(m.name, m.data); };
  s.onclose = () => { if (ws !== s) return; ws = null; set({ online: false }); if (token && S.phase === 'ready') { timer = setTimeout(connect, wait); wait = Math.min(wait * 1.7, 15_000); } };
}
export function disconnect(): void { const s = ws; ws = null; s?.close(); set({ online: false }); }

export interface Loaded<T = any> { data: T | undefined; error: string; loading: boolean; reload(): Promise<void>; mutate(v: T): void }
/** Loads a route, keeps the old answer visible while refreshing, and refreshes when one of the events arrives. */
export function useApi<T = any>(path: string | null, events: string[] = [], every = 0): Loaded<T> {
  const [st, put] = useState<{ data?: T; error: string; loading: boolean; path: string | null }>({ error: '', loading: !!path, path }), seq = useRef(0), alive = useRef(true);
  const load = async (): Promise<void> => { if (!path) return; const n = ++seq.current; try { const data = await api.get(path); if (alive.current && n === seq.current) put({ data, error: '', loading: false, path }); } catch (e) { if (alive.current && n === seq.current) put((o) => ({ data: o.path === path ? o.data : undefined, error: msg(e), loading: false, path })); } };
  useEffect(() => { alive.current = true; put((o) => ({ data: o.path === path ? o.data : undefined, error: '', loading: !!path, path })); void load(); let d: ReturnType<typeof setTimeout> | undefined; const off = onEvent((n) => { if (n === 'connected' || events.includes(n)) { clearTimeout(d); d = setTimeout(() => void load(), 250); } }), iv = every ? setInterval(() => { if (!document.hidden) void load(); }, every) : undefined; return () => { alive.current = false; off(); clearTimeout(d); clearInterval(iv); }; }, [path]);
  return { data: st.data, error: st.error, loading: st.loading, reload: load, mutate: (v) => put({ data: v, error: '', loading: false, path }) };
}

export async function patchSettings(p: Record<string, Record<string, unknown>>, quiet = false): Promise<boolean> {
  const old = S.settings, next = { ...old }; for (const [g, v] of Object.entries(p)) next[g] = { ...next[g], ...v }; set({ settings: next });
  try { const r = await api.patch('/api/settings', p); set({ settings: r?.general ? r : next }); try { localStorage.setItem('jarvis.lang', lang()); } catch { /* ignore */ } if (!quiet) toast(t('Opgeslagen', 'Saved')); return true; } catch (e) { set({ settings: old }); toast(msg(e), 'error'); return false; }
}

/** Reads a server-sent event stream from a POST. */
export async function stream(path: string, body: unknown, on: (event: string, data: any) => void, signal: AbortSignal): Promise<void> {
  const r = await raw('POST', path, body, { signal, headers: { accept: 'text/event-stream' } }), rd = r.body!.getReader(), dec = new TextDecoder(); let buf = '';
  for (;;) { const { done, value } = await rd.read(); buf += done ? dec.decode() + '\n\n' : dec.decode(value, { stream: true }); let i; while ((i = buf.search(/\r?\n\r?\n/)) >= 0) { const b = buf.slice(0, i); buf = buf.slice(i).replace(/^\r?\n\r?\n/, ''); let ev = 'message', d = ''; for (const l of b.split(/\r?\n/)) { if (l.startsWith('event:')) ev = l.slice(6).trim(); else if (l.startsWith('data:')) d += (d ? '\n' : '') + l.slice(5).replace(/^ /, ''); } if (d) { let v: any = d; try { v = JSON.parse(d); } catch { /* text */ } on(ev, v); } } if (done) return; }
}
