import { Worker } from 'node:worker_threads';
import { errMsg } from '../lib/util.ts';

export type Broker = (name: string, args: any[]) => Promise<unknown>;
export interface SandboxResult { ok: boolean; value?: any; error?: string; logs: string[]; calls: { name: string; ms: number; ok: boolean }[]; ms: number; cpuMs: number }
const DEV = import.meta.url.endsWith('.ts');
const WORKER = new URL(DEV ? './worker.ts' : './skill-worker.mjs', import.meta.url);

/** Starts a fresh isolated thread for every run and stops it afterwards, so nothing can leak between runs. */
export function runSandboxed(o: { code: string; action: string; args: unknown; broker: Broker; ctx: { lang: string; settings: Record<string, unknown>; timezone: string }; signal?: AbortSignal; timeoutMs?: number; cpuMs?: number; memoryMb?: number; maxCalls?: number }): Promise<SandboxResult> {
  const t0 = performance.now(), logs: string[] = [], calls: SandboxResult['calls'] = [], limit = o.maxCalls ?? 200;
  return new Promise((resolve) => {
    const w = new Worker(WORKER, { workerData: { code: o.code, action: o.action, args: o.args, ctx: o.ctx, cpuMs: o.cpuMs ?? 5000, memoryMb: o.memoryMb ?? 64 }, env: {}, execArgv: DEV ? ['--no-warnings'] : [], resourceLimits: { maxOldGenerationSizeMb: 160, stackSizeMb: 8 }, stdout: true, stderr: true });
    let over = false;
    const end = (r: { ok: boolean; value?: any; error?: string; cpuMs?: number }): void => { if (over) return; over = true; clearTimeout(timer); o.signal?.removeEventListener('abort', stop); void w.terminate(); resolve({ ok: r.ok, value: r.value, error: r.error, logs, calls, ms: Math.round(performance.now() - t0), cpuMs: r.cpuMs ?? 0 }); };
    const stop = (): void => end({ ok: false, error: 'Afgebroken' });
    const timer = setTimeout(() => end({ ok: false, error: `De skill was na ${Math.round((o.timeoutMs ?? 60_000) / 1000)} s nog niet klaar.` }), o.timeoutMs ?? 60_000);
    o.signal?.addEventListener('abort', stop, { once: true });
    w.on('error', (e) => end({ ok: false, error: `De zandbak stopte: ${errMsg(e)}` })); w.on('exit', () => end({ ok: false, error: 'De zandbak stopte onverwacht.' }));
    w.on('message', async (m: any) => {
      if (over) return;
      if (m.type === 'done') { end(m.ok ? { ok: true, value: m.value, cpuMs: m.cpuMs } : { ok: false, error: String(m.value), cpuMs: m.cpuMs }); return; }
      const args = JSON.parse(m.args) as any[], at = performance.now(); let reply: { value?: unknown; error?: string };
      if (m.name === 'log') { if (logs.length < 200) logs.push(String(args[0]).slice(0, 1000)); reply = { value: null }; }
      else if (calls.length >= limit) reply = { error: `Deze skill mag maximaal ${limit} aanroepen per keer doen.` };
      else { const c = { name: m.name, ms: 0, ok: false }; calls.push(c); try { reply = { value: await o.broker(m.name, args) }; c.ok = true; } catch (e) { reply = { error: errMsg(e) }; } c.ms = Math.round(performance.now() - at); }
      if (!over) w.postMessage({ id: m.id, payload: JSON.stringify(reply) });
    });
  });
}
