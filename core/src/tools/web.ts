import { createWriteStream, existsSync, mkdirSync, renameSync, rmSync, statSync } from 'node:fs';
import { basename, extname, join, parse } from 'node:path';
import { HttpError } from '../lib/http.ts';
import { errMsg, truncate } from '../lib/util.ts';
import { guardedFetch, hostIsPrivate } from '../security/netguard.ts';

const ENT: Record<string, string> = { amp: '&', lt: '<', gt: '>', quot: '"', apos: "'", nbsp: ' ', euro: '€', copy: '©', reg: '®', hellip: '…', ndash: '–', mdash: '—', lsquo: '‘', rsquo: '’', ldquo: '“', rdquo: '”', eacute: 'é', euml: 'ë', iuml: 'ï', ouml: 'ö', uuml: 'ü', agrave: 'à', egrave: 'è', deg: '°', middot: '·', bull: '•', times: '×' };
export const decodeHtml = (s: string): string => s.replace(/&(#x?[0-9a-f]+|\w+);/gi, (m, e: string) => (e[0] === '#' ? String.fromCodePoint(Math.min(0x10ffff, (e[1] === 'x' || e[1] === 'X' ? parseInt(e.slice(2), 16) : +e.slice(1)) || 32)) : ENT[e.toLowerCase()] ?? m));

export interface Page { url: string; title: string; description: string; text: string; links: { text: string; url: string }[]; truncated: boolean }
/** Readable text of an HTML page without menus, scripts and adverts. */
export function htmlToText(html: string, base: string): Omit<Page, 'truncated'> {
  const title = decodeHtml(/<title[^>]*>([\s\S]*?)<\/title>/i.exec(html)?.[1] ?? '').replace(/\s+/g, ' ').trim();
  const description = decodeHtml(/<meta[^>]+(?:name|property)=["'](?:og:)?description["'][^>]+content=["']([^"']*)/i.exec(html)?.[1] ?? '').trim();
  let h = html.replace(/<!--[\s\S]*?-->/g, '').replace(/<(script|style|noscript|svg|template|iframe|form|button|select)\b[\s\S]*?<\/\1>/gi, ' ');
  const main = /<(main|article)\b[^>]*>([\s\S]*?)<\/\1>/i.exec(h)?.[2];
  h = main && main.replace(/<[^>]+>/g, '').trim().length > 400 ? main : h.replace(/<(nav|header|footer|aside)\b[\s\S]*?<\/\1>/gi, ' ');
  const links: { text: string; url: string }[] = [];
  for (const m of h.matchAll(/<a\b[^>]*href=["']([^"'#][^"']*)["'][^>]*>([\s\S]*?)<\/a>/gi)) { const text = decodeHtml(m[2].replace(/<[^>]+>/g, ' ')).replace(/\s+/g, ' ').trim(); if (text.length < 3 || links.length > 60) continue; try { const u = new URL(decodeHtml(m[1]), base); if (/^https?:$/.test(u.protocol) && !links.some((l) => l.url === u.href)) links.push({ text: text.slice(0, 120), url: u.href }); } catch { /* malformed */ } }
  const text = decodeHtml(h.replace(/<(h[1-6])\b[^>]*>/gi, '\n\n## ').replace(/<li\b[^>]*>/gi, '\n- ').replace(/<(br|hr)\s*\/?>/gi, '\n').replace(/<\/?(p|div|section|tr|table|ul|ol|h[1-6]|blockquote|pre|dt|dd)\b[^>]*>/gi, '\n').replace(/<\/t[dh]>/gi, ' | ').replace(/<[^>]+>/g, ' ')).replace(/[ \t\u00a0]+/g, ' ').replace(/ ?\n ?/g, '\n').replace(/\n{3,}/g, '\n\n').trim();
  return { url: base, title, description, text, links };
}

export interface WebConfig { searx(): string | null; braveKey(): string | null; freeLlm(): { base: string; key: string } | null }
export interface Hit { title: string; url: string; snippet: string }

export class Web {
  private cfg: WebConfig; constructor(cfg: WebConfig) { this.cfg = cfg; }

  async read(url: string, o: { max?: number; allowPrivate?: boolean; signal?: AbortSignal } = {}): Promise<Page> {
    const u = /^https?:/i.test(url) ? url : `https://${url}`, r = await guardedFetch(u, { headers: { accept: 'text/html,application/xhtml+xml,text/plain,application/json;q=0.9,*/*;q=0.5', 'accept-language': 'nl,en;q=0.8' } }, { allowPrivate: o.allowPrivate, signal: o.signal, maxBytes: 4 << 20 });
    if (r.status >= 400) throw new HttpError(502, `${new URL(r.url).hostname} gaf fout ${r.status}.`);
    const type = r.headers['content-type'] ?? '', max = o.max ?? 10_000;
    if (!/text|json|xml|javascript/.test(type) && type) throw new HttpError(415, `Dit is geen leesbare pagina (${type.split(';')[0]}). Gebruik downloaden voor bestanden.`);
    const charset = /charset=([\w-]+)/i.exec(type)?.[1] ?? 'utf-8'; let body: string; try { body = new TextDecoder(charset).decode(r.body); } catch { body = r.body.toString('utf8'); }
    const p = /html/.test(type) || /^\s*<(!doctype|html)/i.test(body) ? htmlToText(body, r.url) : { url: r.url, title: basename(new URL(r.url).pathname), description: '', text: body, links: [] };
    return { ...p, text: truncate(p.text, max), truncated: p.text.length > max || r.truncated };
  }

  /** Tries the search sources the user connected first, then free public ones. Says which source answered. */
  async search(q: string, limit = 6, signal?: AbortSignal): Promise<{ source: string; results: Hit[] }> {
    const errors: string[] = [], tries: [string, () => Promise<Hit[]>][] = [];
    const searx = this.cfg.searx(), brave = this.cfg.braveKey(), free = this.cfg.freeLlm();
    if (searx) tries.push(['SearXNG', async () => { const r = await guardedFetch(`${searx.replace(/\/+$/, '')}/search?format=json&q=${encodeURIComponent(q)}`, {}, { allowPrivate: true, signal, timeoutMs: 12_000 }); if (r.status !== 200) throw new Error(`fout ${r.status}`); return JSON.parse(r.body.toString()).results.map((x: any) => ({ title: x.title, url: x.url, snippet: x.content ?? '' })); }]);
    if (brave) tries.push(['Brave', async () => { const r = await guardedFetch(`https://api.search.brave.com/res/v1/web/search?q=${encodeURIComponent(q)}&count=${limit}`, { headers: { 'x-subscription-token': brave, accept: 'application/json' } }, { signal, timeoutMs: 12_000 }); if (r.status !== 200) throw new Error(`fout ${r.status}`); return (JSON.parse(r.body.toString()).web?.results ?? []).map((x: any) => ({ title: x.title, url: x.url, snippet: decodeHtml(String(x.description ?? '').replace(/<[^>]+>/g, '')) })); }]);
    if (free) tries.push(['FreeLLMAPI', async () => { const r = await guardedFetch(`${free.base}/search`, { method: 'POST', headers: { 'content-type': 'application/json', authorization: `Bearer ${free.key}` }, body: JSON.stringify({ query: q, max_results: limit }) }, { allowPrivate: true, signal, timeoutMs: 15_000 }); if (r.status !== 200) throw new Error(`fout ${r.status}`); return (JSON.parse(r.body.toString()).results ?? []).map((x: any) => ({ title: x.title ?? x.url, url: x.url, snippet: x.content ?? x.snippet ?? '' })); }]);
    tries.push(['DuckDuckGo', async () => {
      const r = await guardedFetch('https://html.duckduckgo.com/html/', { method: 'POST', headers: { 'content-type': 'application/x-www-form-urlencoded' }, body: `q=${encodeURIComponent(q)}&kl=nl-nl` }, { signal, timeoutMs: 12_000 });
      if (r.status !== 200) throw new Error(`fout ${r.status}`);
      const hits = parseDdg(r.body.toString('utf8')); if (!hits.length) throw new Error('geen resultaten of geblokkeerd'); return hits;
    }]);
    tries.push(['Wikipedia', async () => { const r = await guardedFetch(`https://nl.wikipedia.org/w/api.php?action=query&list=search&format=json&srlimit=${limit}&srsearch=${encodeURIComponent(q)}`, {}, { signal, timeoutMs: 12_000 }); if (r.status !== 200) throw new Error(`fout ${r.status}`); return JSON.parse(r.body.toString()).query.search.map((x: any) => ({ title: x.title, url: `https://nl.wikipedia.org/wiki/${encodeURIComponent(x.title.replace(/ /g, '_'))}`, snippet: decodeHtml(x.snippet.replace(/<[^>]+>/g, '')) })); }]);
    for (const [source, fn] of tries) { try { const r = (await fn()).filter((h) => h.url && h.title); if (r.length) return { source, results: r.slice(0, limit).map((h) => ({ ...h, snippet: h.snippet.slice(0, 400) })) }; errors.push(`${source}: niets gevonden`); } catch (e) { errors.push(`${source}: ${errMsg(e)}`); } if (signal?.aborted) break; }
    throw new HttpError(502, `Zoeken op internet lukt nu niet (${errors.join('; ')}).`, 'search_failed');
  }

  async download(url: string, dir: string, o: { name?: string; maxMb?: number; allowPrivate?: boolean; signal?: AbortSignal; onProgress?: (n: number, total: number) => void } = {}): Promise<{ path: string; size: number; type: string }> {
    let u = new URL(/^https?:/i.test(url) ? url : `https://${url}`); const max = (o.maxMb ?? 2048) * 1048576;
    let res: Response | null = null;
    for (let hop = 0; hop < 6; hop++) {
      if (!/^https?:$/.test(u.protocol)) throw new HttpError(400, 'Alleen http(s)-downloads zijn toegestaan.');
      if (!o.allowPrivate && await hostIsPrivate(u.hostname)) throw new HttpError(403, `${u.hostname} ligt in je eigen netwerk; daarvoor is aparte toestemming nodig.`);
      res = await fetch(u, { redirect: 'manual', signal: o.signal }); const loc = res.headers.get('location');
      if (loc && res.status >= 300 && res.status < 400) { await res.body?.cancel(); u = new URL(loc, u); res = null; continue; }
      break;
    }
    if (!res?.ok || !res.body) throw new HttpError(502, `Download mislukt${res ? ` (${res.status})` : ''}.`);
    const total = Number(res.headers.get('content-length') ?? 0); if (total > max) { await res.body.cancel(); throw new HttpError(413, 'Dit bestand is te groot.'); }
    const cd = res.headers.get('content-disposition') ?? '', fromCd = decodeURIComponent(/filename\*=UTF-8''([^;]+)/i.exec(cd)?.[1] ?? /filename="?([^";]+)/i.exec(cd)?.[1] ?? '');
    const name = (o.name || fromCd || decodeURIComponent(basename(u.pathname)) || 'download').replace(/[\\/:*?"<>|\0-\x1f]+/g, '_').replace(/^\.+/, '').slice(0, 150) || 'download';
    mkdirSync(dir, { recursive: true }); let path = join(dir, name); for (let i = 2; existsSync(path); i++) path = join(dir, `${parse(name).name} (${i})${extname(name)}`);
    const tmp = path + '.part', out = createWriteStream(tmp); let n = 0, last = 0;
    try {
      for await (const c of res.body as any) { n += c.length; if (n > max) throw new HttpError(413, 'Dit bestand is te groot.'); if (!out.write(c)) await new Promise<void>((r) => { out.once('drain', () => r()); }); if (Date.now() - last > 500) { last = Date.now(); o.onProgress?.(n, total); } }
      await new Promise<void>((r) => { out.end(() => r()); });
      if (total && n !== total && !res.headers.get('content-encoding')) throw new Error('De download is niet compleet.');
      renameSync(tmp, path);
    } catch (e) { out.destroy(); rmSync(tmp, { force: true }); throw e; }
    return { path, size: statSync(path).size, type: res.headers.get('content-type') ?? '' };
  }
}
export function parseDdg(html: string): Hit[] {
  const out: Hit[] = [];
  for (const m of html.matchAll(/<a[^>]+class="result__a"[^>]+href="([^"]+)"[^>]*>([\s\S]*?)<\/a>([\s\S]*?)(?=<a[^>]+class="result__a"|$)/g)) {
    let url = decodeHtml(m[1]); const real = /[?&]uddg=([^&]+)/.exec(url)?.[1]; if (real) url = decodeURIComponent(real);
    if (!/^https?:/.test(url) || /duckduckgo\.com\/y\.js/.test(url)) continue;
    out.push({ title: decodeHtml(m[2].replace(/<[^>]+>/g, '')).trim(), url, snippet: decodeHtml((/class="result__snippet"[^>]*>([\s\S]*?)<\/a>/.exec(m[3])?.[1] ?? '').replace(/<[^>]+>/g, '')).trim() });
  }
  return out;
}
