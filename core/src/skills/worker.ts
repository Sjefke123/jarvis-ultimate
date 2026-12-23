import { parentPort, workerData } from 'node:worker_threads';
import { newQuickJSWASMModuleFromVariant, type QuickJSDeferredPromise } from 'quickjs-emscripten-core';
import { PRELUDE } from './prelude.ts';
import variant from '@jitl/quickjs-singlefile-mjs-release-sync';

/**
 * Runs one skill action inside QuickJS: a separate JavaScript engine compiled to WebAssembly, in its own thread.
 * The skill has no Node.js, no files, no network and no environment. Everything goes through `__call`, which the core checks.
 */
const { code, action, args, ctx, cpuMs, memoryMb } = workerData as { code: string; action: string; args: unknown; ctx: unknown; cpuMs: number; memoryMb: number };
const port = parentPort!;

async function main(): Promise<void> {
  const quick = await newQuickJSWASMModuleFromVariant(variant as any), rt = quick.newRuntime(), vm = rt.newContext();
  rt.setMemoryLimit(memoryMb * 1048576); rt.setMaxStackSize(512 * 1024);
  let used = 0, slice = performance.now();
  rt.setInterruptHandler(() => used + performance.now() - slice > cpuMs);
  const timed = <T>(fn: () => T): T => { slice = performance.now(); try { return fn(); } finally { used += performance.now() - slice; } };
  const pending = new Map<number, QuickJSDeferredPromise>(); let seq = 0;
  const pump = () => { const r = timed(() => rt.executePendingJobs()); if (r.error) { const e = vm.dump(r.error); r.error.dispose(); finish(false, describe(e)); } };
  const call = vm.newFunction('__call', (n, a) => { const d = vm.newPromise(), cid = ++seq; pending.set(cid, d); port.postMessage({ type: 'call', id: cid, name: vm.getString(n), args: vm.getString(a) }); return d.handle; });
  vm.setProp(vm.global, '__call', call); call.dispose();
  const c = vm.newString(JSON.stringify(ctx)); vm.setProp(vm.global, '__ctx', c); c.dispose();

  let done = false;
  const finish = (ok: boolean, value: unknown): void => { if (done) return; done = true; port.postMessage({ type: 'done', ok, value, cpuMs: Math.round(used) }); };
  const describe = (e: any): string => { const m = typeof e === 'object' && e ? `${e.name && e.name !== 'Error' ? e.name + ': ' : ''}${e.message ?? JSON.stringify(e)}` : String(e); const at = typeof e?.stack === 'string' ? /main\.js:(\d+)/.exec(e.stack)?.[1] : null; return (/interrupted/.test(m) ? `De skill gebruikte te lang de processor (max ${cpuMs / 1000} s).` : /out of memory/.test(m) ? `De skill gebruikte te veel geheugen (max ${memoryMb} MB).` : m) + (at ? ` (regel ${at})` : ''); };

  port.on('message', (m: { id: number; payload: string }) => { const d = pending.get(m.id); if (!d || done) return; pending.delete(m.id); const h = vm.newString(m.payload); d.resolve(h); h.dispose(); pump(); });
  for (const [src, name] of [[PRELUDE, 'prelude.js'], [code, 'main.js']]) { const r = timed(() => vm.evalCode(src, name)); if (r.error) { const e = vm.dump(r.error); r.error.dispose(); finish(false, describe(e)); return; } r.value.dispose(); }
  const run = timed(() => vm.evalCode(`(async () => { const f = actions[${JSON.stringify(action)}]; if (typeof f !== 'function') throw new Error('Actie "${action.replace(/[^\w-]/g, '')}" bestaat niet in deze skill.'); const r = await f(${JSON.stringify(args ?? {})}, jarvis); const t = JSON.stringify(r === undefined ? null : r); return t === undefined ? 'null' : t; })()`, 'start.js'));
  if (run.error) { const e = vm.dump(run.error); run.error.dispose(); finish(false, describe(e)); return; }
  const settled = vm.resolvePromise(run.value); run.value.dispose(); pump();
  const res = await settled;
  if (res.error) { const e = vm.dump(res.error); res.error.dispose(); finish(false, describe(e)); } else { const t = vm.getString(res.value); res.value.dispose(); if (t.length > 1_000_000) finish(false, 'Het resultaat van de skill is te groot.'); else finish(true, JSON.parse(t)); }
}
main().catch((e) => port.postMessage({ type: 'done', ok: false, value: String(e?.message ?? e), cpuMs: 0 }));
