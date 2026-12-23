import { mkdirSync, mkdtempSync, rmSync } from 'node:fs';
import http from 'node:http';
import type { AddressInfo } from 'node:net';
import os from 'node:os';
import { join } from 'node:path';
import { Bus } from '../src/lib/bus.ts';
import { Db } from '../src/lib/db.ts';
import { Logger } from '../src/lib/log.ts';
import { Audit } from '../src/security/audit.ts';
import { Permissions } from '../src/security/permissions.ts';
import { Vault } from '../src/security/vault.ts';
import { SettingsStore } from '../src/config.ts';
import { LocalEngine } from '../src/ai/local.ts';
import { AiRouter } from '../src/ai/router.ts';

export function tmp(): { dir: string; clean(): void } { const dir = mkdtempSync(join(os.tmpdir(), 'jarvis-test-')); return { dir, clean: () => rmSync(dir, { recursive: true, force: true, maxRetries: 3 }) }; }

/** The base services on a real database, without a network. */
export function base(dir: string) {
  const bus = new Bus(), logger = new Logger(null, bus, true), log = logger.scope('test'), db = new Db(join(dir, 'jarvis.db')), vault = new Vault(db, join(dir, 'vault.key'), ''), settings = new SettingsStore(db, bus);
  settings.patch({ files: { workspace: join(dir, 'werk'), roots: [join(dir, 'map')] } });
  const audit = new Audit(db, bus), perms = new Permissions(db, bus, audit), local = new LocalEngine(join(dir, 'data'), () => settings.all.local, log, bus), ai = new AiRouter(db, vault, settings, local, log, bus);
  return { bus, logger, log, db, vault, settings, audit, perms, local, ai, async close() { await local.close(); db.close(); } };
}

export interface FakeCall { body: any; headers: http.IncomingHttpHeaders }
/** A real HTTP server speaking the OpenAI protocol. `reply` decides what the "model" says, so failures and tool calls can be tested exactly. */
export async function fakeAi(reply: (c: FakeCall, n: number) => { text?: string; tools?: { name: string; args: any }[]; status?: number; headers?: Record<string, string>; error?: string; cut?: boolean; delayMs?: number }, models: string[] = ['test-70b']) {
  const calls: FakeCall[] = [];
  const srv = http.createServer((req, res) => {
    const parts: Buffer[] = []; req.on('data', (d) => parts.push(d)); req.on('end', async () => {
      if (req.url!.endsWith('/models')) { res.setHeader('content-type', 'application/json'); res.end(JSON.stringify({ object: 'list', data: models.map((id) => ({ id })) })); return; }
      if (req.method === 'GET') { res.writeHead(404); res.end('{}'); return; }
      const c = { body: JSON.parse(Buffer.concat(parts).toString() || '{}'), headers: req.headers }; calls.push(c); const r = reply(c, calls.length);
      if (r.delayMs) await new Promise((x) => { setTimeout(x, r.delayMs); });
      if (r.status && r.status >= 400) { res.writeHead(r.status, { 'content-type': 'application/json', ...r.headers }); res.end(JSON.stringify({ error: { message: r.error ?? 'fout' } })); return; }
      res.writeHead(200, { 'content-type': 'text/event-stream', ...r.headers });
      const send = (d: any, finish: string | null = null) => res.write(`data: ${JSON.stringify({ choices: [{ index: 0, delta: d, finish_reason: finish }] })}\n\n`);
      for (const t of (r.text ?? '').match(/[\s\S]{1,12}/g) ?? []) send({ content: t });
      if (r.cut) { res.destroy(); return; }
      r.tools?.forEach((t, i) => { send({ tool_calls: [{ index: i, id: `call_${i}`, type: 'function', function: { name: t.name, arguments: '' } }] }); send({ tool_calls: [{ index: i, function: { arguments: JSON.stringify(t.args) } }] }); });
      send({}, r.tools?.length ? 'tool_calls' : 'stop'); res.write(`data: ${JSON.stringify({ choices: [], usage: { prompt_tokens: 50, completion_tokens: 20 } })}\n\n`); res.end('data: [DONE]\n\n');
    });
  });
  await new Promise<void>((r) => { srv.listen(0, '127.0.0.1', () => r()); });
  return { url: `http://127.0.0.1:${(srv.address() as AddressInfo).port}/v1`, calls, close: () => new Promise<void>((r) => { srv.closeAllConnections(); srv.close(() => r()); }) };
}
export async function until(fn: () => boolean | Promise<boolean>, ms = 5000): Promise<void> { const t = Date.now(); while (!(await fn())) { if (Date.now() - t > ms) throw new Error('Wachten duurde te lang'); await new Promise((r) => { setTimeout(r, 25); }); } }

/** A complete JARVIS with API on a free port and an AI that answers exactly as the test wants. */
export async function jarvis(reply: Parameters<typeof fakeAi>[0] = () => ({ text: 'Prima.' })) {
  const { Core } = await import('../src/core.ts'), { serve } = await import('../src/api/api.ts'); const t = tmp(), data = join(t.dir, 'data'), map = join(t.dir, 'map'); mkdirSync(data); mkdirSync(map); const ai = await fakeAi(reply), k = new Core(data, { quiet: true });
  k.settings.patch({ files: { workspace: join(t.dir, 'werk'), roots: [join(t.dir, 'map')] }, learning: { selfEvaluate: false }, memory: { autoLearn: false } }); k.ai.save({ type: 'openai', name: 'Test-AI', baseUrl: ai.url }); const s = await serve(k, { port: 0, host: '127.0.0.1', staticDir: null }), url = `http://127.0.0.1:${s.port}`; let token = '';
  const api = async (method: string, path: string, body?: any, o: { token?: string; headers?: Record<string, string> } = {}): Promise<{ status: number; body: any }> => { const r = await fetch(url + path, { method, headers: { ...(o.token ?? token ? { authorization: `Bearer ${o.token ?? token}` } : {}), 'content-type': 'application/json', ...o.headers }, body: body === undefined ? undefined : JSON.stringify(body) }), x = await r.text(); let j: any = x; try { j = JSON.parse(x); } catch { /* text */ } return { status: r.status, body: j }; };
  const chat = async (text: string, o: any = {}, on?: (e: string, d: any) => void): Promise<{ events: { e: string; d: any }[]; final: any }> => { const r = await fetch(url + '/api/chat', { method: 'POST', headers: { authorization: `Bearer ${token}`, 'content-type': 'application/json' }, body: JSON.stringify({ text, ...o }) }), events: { e: string; d: any }[] = []; let buf = ''; const dec = new TextDecoder(); for await (const c of r.body as any) { buf += dec.decode(c, { stream: true }); let i; while ((i = buf.indexOf('\n\n')) >= 0) { const b = buf.slice(0, i); buf = buf.slice(i + 2); const e = /^event: (.*)$/m.exec(b)?.[1], d = /^data: (.*)$/m.exec(b)?.[1]; if (e && d) { const x = JSON.parse(d); events.push({ e, d: x }); on?.(e, x); } } } return { events, final: events.find((x) => x.e === 'final' || x.e === 'error')?.d }; };
  return { k, s, url, dir: data, map, ai, api, chat, get token() { return token; }, async login() { const r = await api('POST', '/api/setup', { password: 'een-goed-wachtwoord', name: 'Tester' }); token = r.body.token; return r; }, async close() { await s.close(); await k.close(); await ai.close(); t.clean(); } };
}
