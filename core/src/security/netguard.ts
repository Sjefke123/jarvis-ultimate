import { lookup } from 'node:dns/promises';
import net from 'node:net';
import { HttpError } from '../lib/http.ts';

/** True for addresses inside the home network, this machine and cloud metadata services. */
export function isPrivateIp(ip: string): boolean {
  const v = ip.replace(/^::ffff:/, '').toLowerCase();
  if (net.isIPv4(v)) {
    const [a, b] = v.split('.').map(Number);
    return a === 0 || a === 10 || a === 127 || (a === 100 && b >= 64 && b <= 127) || (a === 169 && b === 254) || (a === 172 && b >= 16 && b <= 31) || (a === 192 && b === 168) || (a === 198 && (b === 18 || b === 19)) || a >= 224;
  }
  return v === '::1' || v === '::' || v.startsWith('fc') || v.startsWith('fd') || v.startsWith('fe8') || v.startsWith('fe9') || v.startsWith('fea') || v.startsWith('feb') || v.startsWith('ff');
}

export async function hostIsPrivate(hostname: string): Promise<boolean> {
  const h = hostname.replace(/^\[|\]$/g, '');
  if (net.isIP(h)) return isPrivateIp(h);
  if (h === 'localhost' || h.endsWith('.localhost') || h.endsWith('.local') || h.endsWith('.lan') || h.endsWith('.home') || h.endsWith('.internal') || h.endsWith('.ts.net') || !h.includes('.')) return true;
  try { return (await lookup(h, { all: true })).some((a) => isPrivateIp(a.address)); } catch { return false; }
}

export const hostMatches = (host: string, pattern: string): boolean => {
  const h = host.toLowerCase(), p = pattern.toLowerCase();
  return p === '*' || h === p || (p.startsWith('*.') && (h.endsWith(p.slice(1)) || h === p.slice(2)));
};

export interface FetchGuard { allowPrivate?: boolean; hosts?: string[]; maxBytes?: number; timeoutMs?: number; signal?: AbortSignal }

/** fetch() for tools and skills: checks every redirect hop, limits size and time, and only allows http(s). */
export async function guardedFetch(url: string, init: { method?: string; headers?: Record<string, string>; body?: string | Uint8Array } = {}, g: FetchGuard = {}): Promise<{ status: number; headers: Record<string, string>; body: Buffer; url: string; truncated: boolean }> {
  const max = g.maxBytes ?? 5 << 20;
  let current = url, method = init.method ?? 'GET', body = init.body, headers: Record<string, string> = { 'user-agent': 'Mozilla/5.0 (compatible; personal-assistant)', ...init.headers };
  const limit = AbortSignal.timeout(g.timeoutMs ?? 20_000), signal = g.signal ? AbortSignal.any([g.signal, limit]) : limit;
  for (let hop = 0; hop < 6; hop++) {
    let u: URL;
    try { u = new URL(current); } catch { throw new HttpError(400, `Ongeldig webadres: ${current.slice(0, 200)}`, 'bad_url'); }
    if (u.protocol !== 'https:' && u.protocol !== 'http:') throw new HttpError(400, `Alleen http(s)-adressen zijn toegestaan, niet ${u.protocol}`, 'bad_url');
    if (g.hosts && !g.hosts.some((p) => hostMatches(u.hostname, p))) throw new HttpError(403, `Geen netwerktoegang tot ${u.hostname}: die host staat niet in de toegestane lijst.`, 'net_denied');
    if (!g.allowPrivate && await hostIsPrivate(u.hostname)) throw new HttpError(403, `${u.hostname} ligt in je eigen netwerk; daarvoor is aparte toestemming nodig.`, 'net_private');
    const res = await fetch(u, { method, headers, body: body as any, redirect: 'manual', signal });
    const loc = res.headers.get('location');
    if (loc && res.status >= 300 && res.status < 400) {
      await res.body?.cancel();
      const next = new URL(loc, u);
      if (next.host !== u.host) { headers = { ...headers }; for (const k of Object.keys(headers)) if (/^(authorization|cookie|x-api-key|.*token.*)$/i.test(k)) delete headers[k]; }
      if (res.status === 303 || ((res.status === 301 || res.status === 302) && method === 'POST')) { method = 'GET'; body = undefined; }
      current = next.href; continue;
    }
    const parts: Buffer[] = []; let n = 0, truncated = false;
    if (res.body) for await (const chunk of res.body as any) { const b = Buffer.from(chunk); if (n + b.length > max) { parts.push(b.subarray(0, max - n)); truncated = true; break; } parts.push(b); n += b.length; }
    return { status: res.status, headers: Object.fromEntries(res.headers), body: Buffer.concat(parts), url: u.href, truncated };
  }
  throw new HttpError(502, 'Te veel doorverwijzingen.', 'redirects');
}
