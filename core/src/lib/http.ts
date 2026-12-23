import http, { type IncomingMessage, type ServerResponse } from 'node:http';
import https from 'node:https';
import net from 'node:net';
import { createReadStream, existsSync, statSync } from 'node:fs';
import { extname, join, normalize, sep } from 'node:path';
import { errMsg } from './util.ts';
import { RateLimiter } from '../security/ratelimit.ts';
import type { Session } from '../security/auth.ts';

export class HttpError extends Error {
  status: number; code: string;
  constructor(status: number, message: string, code = 'error') { super(message); this.status = status; this.code = code; }
}

export interface Ctx {
  req: IncomingMessage; res: ServerResponse; url: URL; params: Record<string, string>; query: Record<string, string>;
  ip: string; loopback: boolean; session: Session | null;
  json<T = any>(): Promise<T>; raw(limit?: number): Promise<Buffer>;
  sse(): { send(event: string, data: unknown): void; close(): void; signal: AbortSignal };
}
type Handler = (c: Ctx) => unknown | Promise<unknown>;
interface Route { method: string; re: RegExp; keys: string[]; handler: Handler; public: boolean; cost: number }

const MIME: Record<string, string> = {
  '.html': 'text/html; charset=utf-8', '.js': 'text/javascript; charset=utf-8', '.css': 'text/css; charset=utf-8', '.svg': 'image/svg+xml', '.png': 'image/png',
  '.ico': 'image/x-icon', '.woff2': 'font/woff2', '.json': 'application/json', '.webmanifest': 'application/manifest+json', '.map': 'application/json', '.apk': 'application/vnd.android.package-archive', '.wasm': 'application/wasm',
};

export const isLoopback = (ip: string): boolean => ip === '::1' || ip.startsWith('127.') || ip.startsWith('::ffff:127.');
/** Tailscale traffic is already encrypted by WireGuard, so plain HTTP is acceptable there. */
export function isTailnet(ip: string): boolean {
  const v4 = ip.replace(/^::ffff:/, '');
  if (net.isIPv4(v4)) { const [a, b] = v4.split('.').map(Number); return a === 100 && b >= 64 && b <= 127; }
  return ip.toLowerCase().startsWith('fd7a:115c:a1e0:');
}

export interface HttpOptions {
  verify(token: string | undefined, ip: string, loopback: boolean): Session | null;
  onError(path: string, e: unknown): void;
  staticDir: string | null;
  allowPlainLan(): boolean;
  allowedHosts(): string[];
}

/** Router plus static files. HTTP and HTTPS share one port: the first byte of a connection tells which one it is. */
export class HttpServer {
  private routes: Route[] = [];
  private opt: HttpOptions;
  private limiter = new RateLimiter(240, 40);
  private plain: http.Server;
  private secure: https.Server | null = null;
  private front: net.Server;
  private sockets = new Set<net.Socket>();
  port = 0;

  constructor(opt: HttpOptions, tls: { key: string; cert: string } | null) {
    this.opt = opt;
    const onReq = (req: IncomingMessage, res: ServerResponse) => { void this.handle(req, res); };
    this.plain = http.createServer({ keepAliveTimeout: 20_000, requestTimeout: 600_000 }, onReq);
    if (tls) this.secure = https.createServer({ ...tls, keepAliveTimeout: 20_000, requestTimeout: 600_000 }, onReq);
    this.front = net.createServer((s) => {
      this.sockets.add(s); s.on('close', () => this.sockets.delete(s)); s.on('error', () => s.destroy());
      s.setTimeout(30_000, () => s.destroy());
      s.once('data', (chunk) => {
        s.setTimeout(0); s.pause(); s.unshift(chunk);
        (chunk[0] === 0x16 && this.secure ? this.secure : this.plain).emit('connection', s);
        process.nextTick(() => s.resume());
      });
    });
  }

  onUpgrade(fn: (req: IncomingMessage, socket: any, head: Buffer) => void): void { this.plain.on('upgrade', fn); this.secure?.on('upgrade', fn); }

  route(spec: string, handler: Handler, opt: { public?: boolean; cost?: number } = {}): void {
    const [method, path] = spec.split(' ');
    const keys: string[] = [];
    const re = new RegExp('^' + path.replace(/:(\w+)(\*)?/g, (_, k, star) => { keys.push(k); return star ? '(.+)' : '([^/]+)'; }) + '$');
    this.routes.push({ method, re, keys, handler, public: !!opt.public, cost: opt.cost ?? 1 });
  }

  /** Guards against DNS rebinding: a web page elsewhere must not reach this server through its own host name. */
  hostAllowed(host: string | undefined): boolean {
    const h = (host ?? '').replace(/:\d+$/, '').replace(/^\[|\]$/g, '').toLowerCase();
    return !h || h === 'localhost' || net.isIP(h) !== 0 || h.endsWith('.ts.net') || h.endsWith('.local') || h.endsWith('.lan') || h.endsWith('.home') || !h.includes('.') || this.opt.allowedHosts().includes(h);
  }

  context(req: IncomingMessage, res: ServerResponse, params: Record<string, string>): Ctx {
    const url = new URL(req.url ?? '/', 'http://x'), ip = req.socket.remoteAddress ?? '', loopback = isLoopback(ip);
    const bearer = /^Bearer (.+)$/i.exec(req.headers.authorization ?? '')?.[1];
    let body: Promise<Buffer> | null = null;
    const raw = (limit = 30 << 20): Promise<Buffer> => (body ??= new Promise((resolve, reject) => {
      const parts: Buffer[] = []; let n = 0;
      req.on('data', (d: Buffer) => { n += d.length; if (n > limit) { reject(new HttpError(413, 'Bestand of bericht is te groot.', 'too_large')); req.destroy(); } else parts.push(d); });
      req.on('end', () => resolve(Buffer.concat(parts))); req.on('error', reject);
    }));
    return {
      req, res, url, params, query: Object.fromEntries(url.searchParams), ip, loopback, raw,
      session: this.opt.verify(bearer, ip, loopback),
      json: async () => { const b = await raw(); if (!b.length) return {} as any; try { return JSON.parse(b.toString('utf8')); } catch { throw new HttpError(400, 'Ongeldige JSON.', 'bad_json'); } },
      sse: () => {
        const ac = new AbortController();
        res.writeHead(200, { 'content-type': 'text/event-stream; charset=utf-8', 'cache-control': 'no-cache', 'x-accel-buffering': 'no' });
        const beat = setInterval(() => res.write(': leef\n\n'), 15_000);
        res.on('close', () => { clearInterval(beat); ac.abort(); });
        return { signal: ac.signal, send: (event, data) => { if (!res.writableEnded) res.write(`event: ${event}\ndata: ${JSON.stringify(data)}\n\n`); }, close: () => { clearInterval(beat); res.end(); } };
      },
    };
  }

  private async handle(req: IncomingMessage, res: ServerResponse): Promise<void> {
    res.setHeader('x-content-type-options', 'nosniff'); res.setHeader('referrer-policy', 'no-referrer'); res.setHeader('x-frame-options', 'DENY');
    const path = (req.url ?? '/').split('?')[0];
    try {
      if (!this.hostAllowed(req.headers.host)) throw new HttpError(421, 'Deze hostnaam is niet toegestaan. Voeg hem toe bij Instellingen → Netwerk.', 'bad_host');
      const ip = req.socket.remoteAddress ?? '';
      const encrypted = !!(req.socket as any).encrypted;
      if (!encrypted && !isLoopback(ip) && !isTailnet(ip) && !this.opt.allowPlainLan()) {
        if (req.method === 'GET' && !path.startsWith('/api/')) { res.writeHead(308, { location: `https://${req.headers.host}${req.url}` }); res.end(); return; }
        throw new HttpError(426, 'Gebruik https:// voor deze verbinding.', 'https_required');
      }
      if (!path.startsWith('/api/') && !path.startsWith('/hook/')) return this.serveStatic(path, req, res);
      const wait = this.limiter.take(ip);
      if (wait && !isLoopback(ip)) { res.setHeader('retry-after', String(wait)); throw new HttpError(429, 'Te veel verzoeken. Probeer het zo weer.', 'rate_limited'); }
      const origin = req.headers.origin;
      if (origin && req.method !== 'GET' && new URL(origin).host !== req.headers.host) throw new HttpError(403, 'Verzoek van een andere website geweigerd.', 'bad_origin');
      let pathOnly = false;
      for (const r of this.routes) {
        const m = r.re.exec(path);
        if (!m) continue;
        if (r.method !== req.method) { pathOnly = true; continue; }
        const c = this.context(req, res, Object.fromEntries(r.keys.map((k, i) => [k, decodeURIComponent(m[i + 1])])));
        if (!r.public && !c.session) throw new HttpError(401, 'Log eerst in.', 'unauthorized');
        const out = await r.handler(c);
        if (res.headersSent || res.writableEnded) return;
        if (Buffer.isBuffer(out)) { res.writeHead(200, { 'content-type': res.getHeader('content-type') as string ?? 'application/octet-stream', 'content-length': out.length }); res.end(out); return; }
        const text = JSON.stringify(out ?? { ok: true });
        res.writeHead(200, { 'content-type': 'application/json; charset=utf-8', 'cache-control': 'no-store', 'content-length': Buffer.byteLength(text) });
        res.end(text);
        return;
      }
      throw new HttpError(pathOnly ? 405 : 404, 'Onbekend adres.', 'not_found');
    } catch (e) {
      const known = e instanceof HttpError;
      if (!known) this.opt.onError(path, e);
      if (res.headersSent) { res.end(); return; }
      const text = JSON.stringify({ error: errMsg(e), code: known ? e.code : 'internal' });
      res.writeHead(known ? e.status : 500, { 'content-type': 'application/json; charset=utf-8', 'content-length': Buffer.byteLength(text) });
      res.end(text);
    }
  }

  private serveStatic(path: string, req: IncomingMessage, res: ServerResponse): void {
    const dir = this.opt.staticDir;
    if (!dir || (req.method !== 'GET' && req.method !== 'HEAD')) throw new HttpError(404, 'Niet gevonden.', 'not_found');
    let file = normalize(join(dir, decodeURIComponent(path)));
    if (file !== dir && !file.startsWith(dir + sep)) throw new HttpError(404, 'Niet gevonden.', 'not_found');
    if (!existsSync(file) || statSync(file).isDirectory()) { if (extname(path)) throw new HttpError(404, 'Niet gevonden.', 'not_found'); file = join(dir, 'index.html'); }
    if (!existsSync(file)) throw new HttpError(503, 'Het dashboard is nog niet gebouwd (npm run build).', 'no_dashboard');
    const ext = extname(file), hashed = /-[A-Z0-9]{8}\./.test(file);
    res.writeHead(200, {
      'content-type': MIME[ext] ?? 'application/octet-stream', 'content-length': statSync(file).size,
      'cache-control': hashed ? 'public, max-age=31536000, immutable' : 'no-cache',
      'content-security-policy': "default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data: blob:; media-src 'self' blob: data:; connect-src 'self' ws: wss:; font-src 'self'; worker-src 'self' blob:; object-src 'none'; base-uri 'none'; form-action 'self'; frame-ancestors 'none'",
      'permissions-policy': 'microphone=(self), camera=(), geolocation=()',
    });
    if (req.method === 'HEAD') { res.end(); return; }
    createReadStream(file).pipe(res);
  }

  listen(port: number, host: string): Promise<number> {
    return new Promise((resolve, reject) => {
      this.front.once('error', reject);
      this.front.listen(port, host, () => { this.port = (this.front.address() as net.AddressInfo).port; resolve(this.port); });
    });
  }
  async close(): Promise<void> {
    await new Promise<void>((r) => { if (!this.front.listening) return r(); this.front.close(() => r()); for (const s of this.sockets) s.destroy(); });
  }
}
