import { createHash, randomBytes } from 'node:crypto';

export const now = (): number => Date.now();
const ABC = '0123456789abcdefghijklmnopqrstuvwxyz';

/** Short unique id such as `mem_4k2...`. Not a secret: use `token()` for secrets. */
export function id(prefix: string, len = 14): string {
  let s = '';
  for (const b of randomBytes(len)) s += ABC[b % 36];
  return `${prefix}_${s}`;
}
export const token = (bytes = 32): string => randomBytes(bytes).toString('base64url');
export const sha256 = (data: string | Uint8Array): string => createHash('sha256').update(data).digest('hex');
export const clamp = (n: number, lo: number, hi: number): number => Math.min(hi, Math.max(lo, n));
export const round = (n: number, d = 1): number => { const f = 10 ** d; return Math.round(n * f) / f; };
export const errMsg = (e: unknown): string => (e instanceof Error ? e.message : typeof e === 'string' ? e : JSON.stringify(e));
export const isObj = (v: unknown): v is Record<string, any> => typeof v === 'object' && v !== null && !Array.isArray(v);

export function sleep(ms: number, signal?: AbortSignal): Promise<void> {
  return new Promise((resolve, reject) => {
    if (signal?.aborted) return reject(new Error('Afgebroken'));
    const done = () => { signal?.removeEventListener('abort', stop); resolve(); };
    const t = setTimeout(done, ms);
    const stop = () => { clearTimeout(t); reject(new Error('Afgebroken')); };
    signal?.addEventListener('abort', stop, { once: true });
  });
}

/** Rejects after `ms`; the underlying work should also listen to its own signal. */
export function withTimeout<T>(p: Promise<T>, ms: number, what: string): Promise<T> {
  let t: NodeJS.Timeout;
  const limit = new Promise<never>((_, rej) => { t = setTimeout(() => rej(new Error(`${what}: geen antwoord binnen ${Math.round(ms / 1000)} s`)), ms); });
  return Promise.race([p, limit]).finally(() => clearTimeout(t));
}

export function truncate(s: string, max: number, note = true): string {
  if (s.length <= max) return s;
  const head = Math.ceil(max * 0.7), tail = max - head;
  return note ? `${s.slice(0, head)}\n… [${s.length - max} tekens weggelaten] …\n${s.slice(-tail)}` : s.slice(0, max - 1) + '…';
}

/** Rough token estimate that is on the safe side for Dutch and code. */
export const estimateTokens = (s: string): number => Math.ceil(s.length / 3.4);

export function parseJson<T = any>(s: string | null | undefined, fallback: T): T {
  if (s == null || s === '') return fallback;
  try { return JSON.parse(s) as T; } catch { return fallback; }
}

export function stripThink(s: string): string {
  return s.replace(/<think(?:ing)?>[\s\S]*?<\/think(?:ing)?>/gi, '').replace(/^[\s\S]*?<\/think(?:ing)?>/i, '').trim();
}

/** Finds the first complete JSON value in free text written by a model and repairs the usual mistakes. */
export function extractJson<T = any>(text: string): T | null {
  const src = stripThink(text);
  const fences = [...src.matchAll(/```(?:json|javascript|js)?\s*\n?([\s\S]*?)```/gi)].map((m) => m[1]);
  for (const cand of [...fences, src]) {
    for (let i = cand.search(/[[{]/); i >= 0 && i < cand.length;) {
      const slice = balanced(cand, i);
      for (const attempt of [slice, repairJson(slice)]) {
        try { const v = JSON.parse(attempt); if (typeof v === 'object' && v !== null) return v as T; } catch { /* next attempt */ }
      }
      const next = cand.slice(i + 1).search(/[[{]/);
      if (next < 0) break;
      i += next + 1;
    }
  }
  return null;
}

function balanced(s: string, start: number): string {
  const stack: string[] = [];
  let inStr = false, esc = false;
  for (let i = start; i < s.length; i++) {
    const c = s[i];
    if (inStr) { if (esc) esc = false; else if (c === '\\') esc = true; else if (c === '"') inStr = false; continue; }
    if (c === '"') inStr = true;
    else if (c === '{') stack.push('}');
    else if (c === '[') stack.push(']');
    else if (c === '}' || c === ']') { stack.pop(); if (!stack.length) return s.slice(start, i + 1); }
  }
  return s.slice(start) + (inStr ? '"' : '') + stack.reverse().join('');
}

function repairJson(s: string): string {
  let out = '', inStr = false, esc = false;
  for (let i = 0; i < s.length; i++) {
    const c = s[i];
    if (inStr) {
      if (esc) { esc = false; out += c; }
      else if (c === '\\') { esc = true; out += c; }
      else if (c === '"') { inStr = false; out += c; }
      else if (c === '\n') out += '\\n';
      else if (c === '\t') out += '\\t';
      else if (c !== '\r') out += c;
    } else if (c === '"') { inStr = true; out += c; }
    else if (c === '/' && s[i + 1] === '/') { while (i < s.length && s[i] !== '\n') i++; }
    else out += c;
  }
  return out
    .replace(/,\s*([}\]])/g, '$1')
    .replace(/([{,]\s*)'([^'\n]*)'\s*:/g, '$1"$2":')
    .replace(/:\s*'([^'\n]*)'/g, ': "$1"')
    .replace(/([{,]\s*)([A-Za-z_][\w-]*)\s*:/g, '$1"$2":')
    .replace(/:\s*True\b/g, ': true').replace(/:\s*False\b/g, ': false').replace(/:\s*None\b/g, ': null');
}

/** Code blocks by language tag; the largest block wins when a model writes several. */
export function extractCode(text: string, langs = ['js', 'javascript', 'ts', 'typescript', '']): string | null {
  const blocks = [...stripThink(text).matchAll(/```([\w+-]*)[^\n]*\n([\s\S]*?)(?:```|$)/g)].filter((m) => langs.includes(m[1].toLowerCase()));
  if (!blocks.length) return null;
  return blocks.sort((a, b) => b[2].length - a[2].length)[0][2].trim();
}

export function norm(s: string): string {
  return s.normalize('NFD').replace(/[\u0300-\u036f]/g, '').toLowerCase().replace(/[^\p{L}\p{N}\s]/gu, ' ').replace(/\s+/g, ' ').trim();
}

export function fmtBytes(n: number): string {
  if (!Number.isFinite(n)) return '?';
  const u = ['B', 'KB', 'MB', 'GB', 'TB'];
  let i = 0;
  while (n >= 1024 && i < u.length - 1) { n /= 1024; i++; }
  return `${n >= 100 || i === 0 ? Math.round(n) : n.toFixed(1)} ${u[i]}`;
}

export function fmtDuration(sec: number): string {
  const d = Math.floor(sec / 86400), h = Math.floor((sec % 86400) / 3600), m = Math.floor((sec % 3600) / 60);
  return d ? `${d}d ${h}u` : h ? `${h}u ${m}m` : m ? `${m}m` : `${Math.round(sec)}s`;
}

export function getPath(o: unknown, path: string): unknown {
  return path.split('.').filter(Boolean).reduce<any>((v, k) => (v == null ? undefined : v[k]), o);
}

export function cmpVersion(a: string, b: string): number {
  const p = (v: string) => v.replace(/^v/, '').split(/[.+-]/).map((x) => (/^\d+$/.test(x) ? +x : -1));
  const x = p(a), y = p(b);
  for (let i = 0; i < Math.max(x.length, y.length); i++) { const d = (x[i] ?? 0) - (y[i] ?? 0); if (d) return Math.sign(d); }
  return 0;
}

/** Runs async work with a limit on how many run at once. */
export async function pool<T, R>(items: T[], limit: number, fn: (t: T, i: number) => Promise<R>): Promise<R[]> {
  const out: R[] = new Array(items.length);
  let next = 0;
  await Promise.all(Array.from({ length: Math.min(limit, items.length) }, async () => {
    while (next < items.length) { const i = next++; out[i] = await fn(items[i], i); }
  }));
  return out;
}
