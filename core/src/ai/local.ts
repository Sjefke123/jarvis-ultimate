import { spawn, execFile, type ChildProcess } from 'node:child_process';
import { existsSync, mkdirSync, readdirSync, rmSync, statSync, chmodSync, renameSync } from 'node:fs';
import { createServer } from 'node:net';
import { basename, delimiter, dirname, join } from 'node:path';
import { token, errMsg, sleep } from '../lib/util.ts';
import type { Log } from '../lib/log.ts';
import type { Bus } from '../lib/bus.ts';
import { detectHardware, fits, freeRamMb, run, type Hardware } from './hardware.ts';
import { readGguf, type GgufInfo } from './gguf.ts';
import { CATALOG, downloadFile, modelPath, resolveRef } from './catalog.ts';
import { describeModel } from './modelinfo.ts';
import { OpenAiProvider } from './providers.ts';
import { AiError, type ChatRequest, type ChatResult, type ModelInfo, type Provider } from './types.ts';

/** Official llama.cpp builds, pinned with checksum so an unexpected file is never executed. */
export const ENGINE_TAG = 'b13642';
const BUILDS: Record<string, { asset: string; sha256: string; variant: string }> = {
  'linux-x64': { asset: 'ubuntu-x64.tar.gz', sha256: '2facaca94bc20f10f734bfdc1d27b031cb1f9b1f7d07b996392d109edcd4e36a', variant: 'cpu' },
  'linux-x64-vulkan': { asset: 'ubuntu-vulkan-x64.tar.gz', sha256: '67486149d89cde5212721e86f3fb8fa10a6f9355162f908f5e93db69fb76d1bc', variant: 'vulkan' },
  'linux-arm64': { asset: 'ubuntu-arm64.tar.gz', sha256: '35a941c03ea8a9b1736fbb3bb6cc669c6f9da52897044ad142b559c432313a5a', variant: 'cpu' },
  'win32-x64': { asset: 'win-cpu-x64.zip', sha256: 'fc193cab4a3bc2b927936e15d541736d66e7b29946ce5e64304bf9ea42aaafb6', variant: 'cpu' },
  'win32-x64-vulkan': { asset: 'win-vulkan-x64.zip', sha256: 'bc28e0f0d391e16449a807cea6ff3ab49b036aaab85c621f5e629d81a30db3b8', variant: 'vulkan' },
  'win32-arm64': { asset: 'win-cpu-arm64.zip', sha256: 'df64853a7ca1f841040d35cbdc4699dadca43a4903bcc8e32f7ccec9131aafb3', variant: 'cpu' },
  'darwin-arm64': { asset: 'macos-arm64.tar.gz', sha256: 'cd5db71ee7df422755713c3d94a3efd8d4bc4c4f58b8ec16f9dc8df11273ebcc', variant: 'metal' },
};

export interface LocalModel { id: string; path: string; info: GgufInfo; mmproj: string | null; running: boolean; catalogId?: string; mtime: number }
interface Running { id: string; proc: ChildProcess; port: number; key: string; api: OpenAiProvider; ready: Promise<void>; lastUsed: number; busy: number; ramMb: number; ctx: number; embedding: boolean; log: string[] }

export interface LocalConfig { extraDirs: string[]; ctx: number; idleMinutes: number; threads: number; maxLoaded: number; gpu: 'auto' | 'off'; enginePath: string }

export class LocalEngine implements Provider {
  id = 'local'; type = 'local'; name = 'Deze computer (llama.cpp)'; local = true;
  private dir: string; private engines: string; private log: Log; private bus: Bus; private cfg: () => LocalConfig;
  private running = new Map<string, Running>(); private ggufCache = new Map<string, GgufInfo>(); private flags: Set<string> | null = null;
  private downloads = new Map<string, { ref: string; done: number; total: number; ac: AbortController; status: string; error?: string }>();
  private reaper: NodeJS.Timeout; private installing: Promise<string> | null = null; private closed = false;

  constructor(dataDir: string, cfg: () => LocalConfig, log: Log, bus: Bus) {
    this.dir = join(dataDir, 'models'); this.engines = join(dataDir, 'engines'); this.cfg = cfg; this.log = log; this.bus = bus;
    this.reaper = setInterval(() => this.reap(), 30_000); this.reaper.unref();
  }

  // ---- engine -------------------------------------------------------------------------------------------------
  private exe = process.platform === 'win32' ? 'llama-server.exe' : 'llama-server';

  binary(): string | null {
    const own = this.cfg().enginePath;
    if (own) return existsSync(own) ? own : null;
    const mine = join(this.engines, `llama-${ENGINE_TAG}`);
    if (existsSync(mine)) { const hit = this.find(mine, this.exe); if (hit) return hit; }
    for (const p of (process.env.PATH ?? '').split(delimiter)) if (p && existsSync(join(p, this.exe))) return join(p, this.exe);
    return null;
  }
  private find(dir: string, name: string): string | null {
    for (const e of readdirSync(dir, { withFileTypes: true })) { const p = join(dir, e.name); if (e.isDirectory()) { const r = this.find(p, name); if (r) return r; } else if (e.name === name) return p; }
    return null;
  }

  async engineStatus(): Promise<{ installed: boolean; path: string | null; version: string | null; tag: string; available: boolean }> {
    const path = this.binary();
    let version: string | null = null;
    if (path) version = await new Promise((r) => { execFile(path, ['--version'], { timeout: 15_000, windowsHide: true, env: this.env(path) }, (_e, out, err) => r(/version:\s*(.+)/.exec(String(out) + String(err))?.[1]?.trim() ?? null)); });
    return { installed: !!path && !!version, path, version, tag: ENGINE_TAG, available: !!BUILDS[`${process.platform}-${process.arch}`] };
  }
  private env(bin: string): NodeJS.ProcessEnv { return process.platform === 'linux' ? { ...process.env, LD_LIBRARY_PATH: [dirname(bin), process.env.LD_LIBRARY_PATH].filter(Boolean).join(':') } : process.env; }

  /** Downloads the pinned build once. Uses the Vulkan build when a real graphics card is present. */
  installEngine(onProgress: (done: number, total: number) => void = () => undefined): Promise<string> {
    return (this.installing ??= this.doInstall(onProgress).finally(() => { this.installing = null; }));
  }
  private async doInstall(onProgress: (done: number, total: number) => void): Promise<string> {
    const have = this.binary(); if (have) return have;
    const hw = await detectHardware(this.dir), base = `${process.platform}-${process.arch}`;
    const wantGpu = this.cfg().gpu === 'auto' && hw.vramMb >= 3500 && !!BUILDS[base + '-vulkan'] && (process.platform !== 'linux' || !!(await run('sh', ['-c', 'ldconfig -p | grep libvulkan.so.1'])));
    const b = BUILDS[wantGpu ? base + '-vulkan' : base];
    if (!b) throw new Error(`Voor ${base} is er geen kant-en-klare llama.cpp. Installeer Ollama of stel zelf een pad naar llama-server in.`);
    const archive = join(this.engines, `llama-${ENGINE_TAG}-${b.asset}`), target = join(this.engines, `llama-${ENGINE_TAG}`), tmp = target + '.tmp';
    this.log.info(`llama.cpp ${ENGINE_TAG} (${b.variant}) downloaden`);
    await downloadFile({ url: `https://github.com/ggml-org/llama.cpp/releases/download/${ENGINE_TAG}/llama-${ENGINE_TAG}-bin-${b.asset}`, size: 0, sha256: b.sha256, name: b.asset }, archive, onProgress);
    rmSync(tmp, { recursive: true, force: true }); mkdirSync(tmp, { recursive: true });
    // Windows 10+ ships bsdtar, which also unpacks zip files.
    await new Promise<void>((ok, fail) => { execFile('tar', ['-xf', archive, '-C', tmp], { timeout: 180_000, windowsHide: true }, (e, _o, err) => (e ? fail(new Error(`Uitpakken mislukt: ${err || e.message}`)) : ok())); });
    rmSync(archive, { force: true }); rmSync(target, { recursive: true, force: true }); renameSync(tmp, target);
    const bin = this.find(target, this.exe);
    if (!bin) throw new Error('llama-server ontbreekt in het gedownloade pakket');
    if (process.platform !== 'win32') chmodSync(bin, 0o755);
    const st = await this.engineStatus();
    if (!st.version) throw new Error('llama-server start niet op deze computer (ontbrekende systeembibliotheek?)');
    this.log.info(`llama.cpp gereed: ${st.version}`); this.bus.emit('models.changed', {});
    return bin;
  }

  // ---- models -------------------------------------------------------------------------------------------------
  list(): LocalModel[] {
    const out: LocalModel[] = [];
    for (const d of [this.dir, ...this.cfg().extraDirs]) {
      if (!existsSync(d)) continue;
      for (const rel of readdirSync(d, { recursive: true }) as string[]) {
        if (!/\.gguf$/i.test(rel) || /mmproj/i.test(rel)) continue;
        const p = join(d, rel);
        try {
          const st = statSync(p), key = `${p}:${st.size}:${st.mtimeMs}`;
          let info = this.ggufCache.get(key);
          if (!info) { info = readGguf(p); this.ggufCache.set(key, info); }
          if (info.projector) continue;
          const mid = basename(p).replace(/\.gguf$/i, ''), proj = p.replace(/\.gguf$/i, '.mmproj.gguf');
          const cat = CATALOG.find((c) => mid.toLowerCase().startsWith(c.id) || (c.hub && mid === c.hub.replace(/^ai\//, '').toLowerCase().replace(/[^a-z0-9.]+/g, '-')));
          out.push({ id: mid, path: p, info, mmproj: existsSync(proj) ? proj : null, running: this.running.has(mid), catalogId: cat?.id, mtime: st.mtimeMs });
        } catch { /* incomplete or foreign file */ }
      }
    }
    return out;
  }

  async models(): Promise<ModelInfo[]> {
    if (!this.binary()) return [];
    return this.list().map((m) => {
      const c = CATALOG.find((x) => x.id === m.catalogId);
      const d = describeModel(m.id, this.id, true, { params: m.info.params, sizeBytes: m.info.sizeBytes, ctx: m.info.ctx, free: true, ready: true, label: c?.name ?? (m.info.name || m.id) });
      if (c) { d.quality = c.quality; d.caps.tools = c.tags.includes('tools'); d.caps.code = c.tags.includes('code'); d.caps.reasoning = c.tags.includes('reasoning'); }
      d.caps.vision = !!m.mmproj; d.caps.embed = m.info.embedding; if (m.info.embedding) d.caps.chat = false;
      return d;
    });
  }

  catalog(hw: Hardware): any[] {
    const have = this.list();
    return CATALOG.map((c) => { const f = fits(c.mb, hw, this.cfg().ctx); return { ...c, fit: f, installed: have.find((h) => h.catalogId === c.id)?.id ?? null, estTps: estimateSpeed(c, hw, f.where) }; })
      .sort((a, b) => Number(b.fit.ok) - Number(a.fit.ok) || (b.estTps ?? 0) - (a.estTps ?? 0));
  }

  downloading(): { ref: string; done: number; total: number; status: string; error?: string }[] { return [...this.downloads.values()].map(({ ac: _ac, ...d }) => d); }
  cancelDownload(ref: string): void { this.downloads.get(ref)?.ac.abort(); this.downloads.delete(ref); }

  async download(ref: string): Promise<string> {
    if (this.downloads.get(ref)?.status === 'bezig') throw new Error('Dit model wordt al gedownload.');
    const d = { ref, done: 0, total: 0, ac: new AbortController(), status: 'bezig' } as { ref: string; done: number; total: number; ac: AbortController; status: string; error?: string };
    this.downloads.set(ref, d);
    const tell = () => this.bus.emit('model.download', { ref, done: d.done, total: d.total, status: d.status, error: d.error });
    try {
      if (!this.binary()) { d.status = 'bezig'; await this.installEngine(); }
      const r = await resolveRef(ref, d.ac.signal);
      const total = r.files.reduce((n, f) => n + f.size, 0); let before = 0; d.total = total; tell();
      for (const f of r.files) { await downloadFile(f, modelPath(this.dir, f.name), (done) => { d.done = before + done; tell(); }, d.ac.signal); before += f.size; }
      d.status = 'klaar'; tell(); this.log.info(`Model ${ref} gedownload van ${r.source}`); this.bus.emit('models.changed', {});
      setTimeout(() => this.downloads.delete(ref), 60_000).unref();
      return basename(modelPath(this.dir, r.files[0].name)).replace(/\.gguf$/i, '');
    } catch (e) { d.status = 'fout'; d.error = errMsg(e); tell(); throw e; }
  }
  async remove(mid: string): Promise<void> {
    const m = this.list().find((x) => x.id === mid);
    if (!m) throw new Error('Model niet gevonden.');
    if (!m.path.startsWith(this.dir)) throw new Error('Dit model staat in je eigen map; verwijder het daar zelf.');
    await this.stop(mid); rmSync(m.path); if (m.mmproj) rmSync(m.mmproj); this.bus.emit('models.changed', {});
  }

  // ---- running ------------------------------------------------------------------------------------------------
  status(): { id: string; port: number; busy: number; idleSec: number; ramMb: number; ctx: number }[] { return [...this.running.values()].map((r) => ({ id: r.id, port: r.port, busy: r.busy, idleSec: Math.round((Date.now() - r.lastUsed) / 1000), ramMb: r.ramMb, ctx: r.ctx })); }

  private async supported(bin: string): Promise<Set<string>> {
    if (this.flags) return this.flags;
    const help = await new Promise<string>((r) => { execFile(bin, ['--help'], { timeout: 20_000, maxBuffer: 8 << 20, windowsHide: true, env: this.env(bin) }, (_e, out, err) => r(String(out) + String(err))); });
    return (this.flags = new Set(help.match(/(?<=^|[\s,])--?[a-z][\w-]*/gm) ?? []));
  }

  async start(mid: string): Promise<Running> {
    if (this.closed) throw new AiError('no_model', 'JARVIS wordt afgesloten');
    const cur = this.running.get(mid);
    if (cur) { await cur.ready; return cur; }
    const m = this.list().find((x) => x.id === mid);
    if (!m) throw new AiError('no_model', `Lokaal model ${mid} is niet gevonden`);
    const bin = this.binary();
    if (!bin) throw new AiError('no_model', 'De lokale AI-motor is nog niet geïnstalleerd');
    const hw = await detectHardware(this.dir), c = this.cfg(), ctx = Math.min(c.ctx, m.info.ctx ?? c.ctx), f = fits(m.info.sizeBytes / 1048576, hw, ctx);
    if (!f.ok) throw new AiError('no_model', `${mid} ${f.note}`);
    // Make room: unload the least recently used idle model first.
    const maxLoaded = Math.max(1, c.maxLoaded);
    const loaded = () => [...this.running.values()].filter((r) => !r.embedding).sort((a, b) => a.lastUsed - b.lastUsed);
    if (!m.info.embedding) for (const r of loaded()) if ((loaded().length >= maxLoaded || freeRamMb() < f.needMb) && !r.busy) await this.stop(r.id);
    const [port, flags] = await Promise.all([freePort(), this.supported(bin)]), key = token(18);
    const threads = c.threads || Math.max(1, Math.min(hw.cores, hw.threads - (hw.threads > 2 ? 1 : 0)));
    const a: string[] = ['-m', m.path, '--host', '127.0.0.1', '--port', String(port), '-c', String(ctx), '-t', String(threads)];
    const opt = (flag: string, ...v: string[]): void => { if (flags.has(flag)) a.push(flag, ...v); };
    opt('--api-key', key); opt('--alias', mid); opt('--parallel', '1');
    if (m.info.embedding) opt('--embeddings'); else { opt('--jinja'); opt('--cache-reuse', '256'); opt('--no-context-shift'); }
    if (m.mmproj) { opt('--mmproj', m.mmproj); }
    if (c.gpu === 'off') opt('-ngl', '0');
    opt(flags.has('--no-ui') ? '--no-ui' : '--no-webui'); opt('--offline');
    this.log.info(`Lokaal model ${mid} starten (${threads} threads, context ${ctx})`);
    const proc = spawn(bin, a, { stdio: ['ignore', 'pipe', 'pipe'], windowsHide: true, env: this.env(bin) });
    const lines: string[] = [];
    const keep = (d: Buffer) => { lines.push(...d.toString().split('\n').filter(Boolean)); if (lines.length > 200) lines.splice(0, 100); };
    proc.stdout!.on('data', keep); proc.stderr!.on('data', keep);
    const api = new OpenAiProvider({ id: 'local', type: 'openai', name: `Lokaal model ${mid}`, baseUrl: `http://127.0.0.1:${port}/v1`, key, options: { engine: 'llama.cpp', local: true } });
    const r: Running = { id: mid, proc, port, key, api, lastUsed: Date.now(), busy: 0, ramMb: f.needMb, ctx, embedding: m.info.embedding, log: lines, ready: Promise.resolve() };
    r.ready = (async () => {
      const t0 = Date.now();
      while (Date.now() - t0 < 240_000) {
        if (proc.exitCode !== null) throw new AiError('server', `Lokaal model stopte bij het laden: ${lines.slice(-4).join(' ').slice(0, 400)}`);
        try { if ((await fetch(`http://127.0.0.1:${port}/health`, { signal: AbortSignal.timeout(2000) })).ok) return; } catch { /* still loading */ }
        await sleep(150);
      }
      throw new AiError('timeout', 'Het lokale model laadt te lang');
    })();
    this.running.set(mid, r);
    proc.on('exit', (code) => { if (this.running.get(mid) === r) { this.running.delete(mid); this.bus.emit('model.stopped', { id: mid, code }); if (code && !this.closed) this.log.warn(`Lokaal model ${mid} is gestopt (code ${code})`); } });
    try { await r.ready; } catch (e) { if (proc.pid) proc.kill(); this.running.delete(mid); throw e; }
    this.log.info(`Lokaal model ${mid} is klaar voor gebruik`); this.bus.emit('model.started', { id: mid });
    return r;
  }
  async stop(mid: string): Promise<void> {
    const r = this.running.get(mid); if (!r) return;
    this.running.delete(mid);
    if (r.proc.exitCode !== null) return;
    await new Promise<void>((ok) => { if (!r.proc.pid) return ok(); const t = setTimeout(() => { r.proc.kill('SIGKILL'); ok(); }, 5000); r.proc.once('exit', () => { clearTimeout(t); ok(); }); r.proc.kill(); });
    this.bus.emit('model.stopped', { id: mid, code: 0 });
  }
  private reap(): void { const max = this.cfg().idleMinutes * 60_000; if (max > 0) for (const r of this.running.values()) if (!r.busy && Date.now() - r.lastUsed > max) { this.log.info(`Lokaal model ${r.id} uitgeladen na ${this.cfg().idleMinutes} min zonder gebruik`); void this.stop(r.id); } }

  private async use<T>(mid: string, fn: (api: OpenAiProvider) => Promise<T>): Promise<T> {
    const r = await this.start(mid); r.busy++; r.lastUsed = Date.now();
    try { return await fn(r.api); } finally { r.busy--; r.lastUsed = Date.now(); }
  }
  chat(model: string, req: ChatRequest): Promise<ChatResult> { return this.use(model, (api) => api.chat(model, req)); }
  embed(model: string, texts: string[], signal?: AbortSignal): Promise<number[][]> { return this.use(model, (api) => api.embed(model, texts, signal)); }

  async close(): Promise<void> { this.closed = true; clearInterval(this.reaper); for (const d of this.downloads.values()) d.ac.abort(); await Promise.all([...this.running.keys()].map((k) => this.stop(k))); }
}

/** Rough tokens per second from memory bandwidth; replaced by a real measurement after the speed test. */
export function estimateSpeed(c: { mb: number; params: number; active: number }, hw: Hardware, where: string): number | null {
  if (where === 'none') return null;
  const activeGb = (c.mb / 1024) * (c.active / c.params), bw = where === 'gpu' ? (hw.unified ? 120 : 220) : hw.threads <= 4 ? 18 : hw.threads <= 8 ? 28 : 45;
  return Math.round(Math.min(250, (bw * 0.7) / Math.max(0.15, activeGb)));
}

export function freePort(): Promise<number> {
  return new Promise((ok, fail) => { const s = createServer(); s.once('error', fail); s.listen(0, '127.0.0.1', () => { const p = (s.address() as any).port; s.close(() => ok(p)); }); });
}
