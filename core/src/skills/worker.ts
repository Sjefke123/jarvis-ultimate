import { parentPort, workerData } from 'node:worker_threads';
import { newQuickJSWASMModuleFromVariant, type QuickJSDeferredPromise } from 'quickjs-emscripten-core';
import variant from '@jitl/quickjs-singlefile-mjs-release-sync';

/**
 * Runs one skill action inside QuickJS: a separate JavaScript engine compiled to WebAssembly, in its own thread.
 * The skill has no Node.js, no files, no network and no environment. Everything goes through `__call`, which the core checks.
 */
const PRELUDE = `
(() => {
  const raw = globalThis.__call; delete globalThis.__call;
  const call = async (name, ...args) => { const r = JSON.parse(await raw(name, JSON.stringify(args))); if (r.error) throw new Error(r.error); return r.value; };
  const wrap = (r) => ({ status: r.status, ok: r.status >= 200 && r.status < 300, headers: r.headers, text: r.text, json() { try { return JSON.parse(r.text); } catch { throw new Error('Het antwoord was geen JSON (status ' + r.status + ').'); } } });
  const req = async (method, url, o = {}) => { const body = o.json !== undefined ? JSON.stringify(o.json) : o.body; return wrap(await call('http', { method, url: String(url), headers: { ...(o.json !== undefined ? { 'content-type': 'application/json' } : {}), ...o.headers }, body, timeoutMs: o.timeoutMs })); };
  const log = (...a) => raw('log', JSON.stringify([a.map((x) => (typeof x === 'string' ? x : JSON.stringify(x))).join(' ')])).then(() => undefined);
  const ctx = JSON.parse(globalThis.__ctx); delete globalThis.__ctx;
  const jarvis = {
    lang: ctx.lang, settings: Object.freeze(ctx.settings), timezone: ctx.timezone, now: () => new Date(),
    http: { get: (u, o) => req('GET', u, o), post: (u, json, o = {}) => req('POST', u, { ...o, json: o.body === undefined ? json : undefined }), request: (u, o = {}) => req((o.method || 'GET').toUpperCase(), u, o) },
    files: { read: (p) => call('files.read', p), write: (p, t) => call('files.write', p, String(t)), list: (p) => call('files.list', p), exists: (p) => call('files.exists', p), search: (o) => call('files.search', o) },
    shell: { run: (c, o) => call('shell.run', String(c), o || {}) },
    server: { list: () => call('server.list'), status: (s) => call('server.status', s || ''), run: (s, c) => call('server.run', s || '', String(c)), logs: (s, o) => call('server.logs', s || '', o || {}) },
    system: { status: () => call('system.status') },
    ai: { ask: (p, o) => call('ai.ask', String(p), o || {}) },
    memory: { search: (q) => call('memory.search', String(q)), save: (t) => call('memory.save', String(t)) },
    store: { get: (k, d) => call('store.get', String(k)).then((v) => (v === null || v === undefined ? d : v)), set: (k, v) => call('store.set', String(k), v), delete: (k) => call('store.delete', String(k)), keys: () => call('store.keys') },
    notify: (t, b) => call('notify', String(t), String(b || '')), tool: (n, a) => call('tool', String(n), a || {}), skill: (id, action, a) => call('skill', String(id), String(action), a || {}),
    sleep: (ms) => call('sleep', Math.min(10000, +ms || 0)), log,
  };
  for (const k of Object.keys(jarvis)) if (jarvis[k] && typeof jarvis[k] === 'object') Object.freeze(jarvis[k]);
  globalThis.jarvis = Object.freeze(jarvis); globalThis.console = { log, info: log, warn: log, error: log }; globalThis.actions = {};
})();`;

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
