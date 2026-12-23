/** What a skill sees. The same text runs on the computer and in the Android app. */
export const PRELUDE = `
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
