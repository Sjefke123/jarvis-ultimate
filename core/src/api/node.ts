import { WebSocket } from 'ws';
import https from 'node:https';
import { existsSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import type { TLSSocket } from 'node:tls';
import { createInterface } from 'node:readline';
import { join } from 'node:path';
import { errMsg } from '../lib/util.ts';
import { closeApp, exec, matchApp, media, openApp, openUrl, processes, shellExec, fmtExec, systemStatus, windows } from '../tools/computer.ts';
import { judgeCommand } from '../security/shellguard.ts';

/** Lets JARVIS on another machine use this computer. JARVIS asks its user for permission; this side refuses blocked commands itself too. */
export async function runNode(o: { url?: string; code?: string; fp?: string; name: string; dataDir: string }): Promise<null> {
  const file = join(o.dataDir, 'node.json'); mkdirSync(o.dataDir, { recursive: true, mode: 0o700 }); let c: { url: string; fp: string; token: string } | null = existsSync(file) ? JSON.parse(readFileSync(file, 'utf8')) : null;
  const agent = (fp: string): https.Agent => { const a = new https.Agent({ rejectUnauthorized: false, keepAlive: false }), make = (a as any).createConnection.bind(a); /* The certificate is self-signed: trust comes from the fingerprint, checked before anything is sent. */ (a as any).createConnection = (opts: any, cb: any) => { const s: TLSSocket = make(opts); s.once('secureConnect', () => { if (s.getPeerCertificate().fingerprint256?.replace(/:/g, '').toLowerCase() !== fp) s.destroy(new Error('De vingerafdruk van JARVIS klopt niet. Verbinding geweigerd.')); }); void cb; return s; }; return a; };
  if (o.url) {
    if (!/^https:\/\//.test(o.url) || !/^[0-9a-f]{64}$/i.test(o.fp ?? '')) throw new Error('Geef --url https://… en --fp met de vingerafdruk uit “jarvis pair”.'); const fp = o.fp!.toLowerCase(), code = o.code ?? await new Promise<string>((ok) => { const r = createInterface({ input: process.stdin, output: process.stdout }); r.question('Koppelcode: ', (a) => { r.close(); ok(a); }); }), body = JSON.stringify({ code, device: o.name, platform: process.platform });
    const r = await new Promise<any>((ok, no) => { const q = https.request(`${o.url}/api/pair/finish`, { method: 'POST', agent: agent(fp), headers: { 'content-type': 'application/json', 'content-length': Buffer.byteLength(body) } }, (s) => { let t = ''; s.on('data', (d) => { t += d; }); s.on('end', () => { const j = JSON.parse(t); if (s.statusCode === 200) ok(j); else no(new Error(j.error)); }); }); q.on('error', no); q.on('socket', (s) => { s.once('secureConnect', () => { if (!s.destroyed) q.end(body); }); }); }); c = { url: o.url, fp, token: r.token }; writeFileSync(file, JSON.stringify(c), { mode: 0o600 }); console.log(`Gekoppeld met ${o.url}`);
  }
  if (!c) throw new Error('Deze computer is nog niet gekoppeld. Gebruik --url, --code en --fp.');
  const S = (description: string) => ({ type: 'string', description }), tools: { name: string; desc: string; params: any; run(a: any): Promise<any> }[] = [
    { name: 'status', desc: 'Processor, geheugen, schijf en batterij', params: {}, run: () => systemStatus(o.dataDir) }, { name: 'open_app', desc: 'Een app openen', params: { name: S('Naam') }, run: (a) => openApp(String(a.name)) }, { name: 'close_app', desc: 'Een app sluiten', params: { name: S('Naam') }, run: (a) => closeApp(String(a.name)) }, { name: 'open_url', desc: 'Een website openen', params: { url: S('Adres') }, run: (a) => openUrl(String(a.url)) },
    { name: 'media', desc: 'Volume en afspelen', params: { action: S('volume, harder, zachter, dempen, pauze, volgende of vorige'), value: { type: 'number', description: 'Volume 0-100' } }, run: (a) => media(String(a.action), a.value) }, { name: 'processes', desc: 'Zwaarste processen', params: {}, run: () => processes('cpu', 12) }, { name: 'windows', desc: 'Open vensters', params: {}, run: () => windows() },
    { name: 'run', desc: 'Een terminalopdracht uitvoeren', params: { command: S('Opdracht') }, run: async (a) => { const j = judgeCommand(String(a.command)); if (j.risk === 'blocked') throw new Error('Deze opdracht wordt op deze computer nooit uitgevoerd.'); return fmtExec(await shellExec(String(a.command), { timeoutMs: 240_000 })); } }];
  let wait = 1000; const go = (): void => { const w = new WebSocket(`${c!.url.replace(/^http/, 'ws')}/ws`, { agent: agent(c!.fp) }); let beat: NodeJS.Timeout | undefined;
    w.on('open', () => w.send(JSON.stringify({ type: 'hello', token: c!.token, device: { name: o.name, platform: process.platform, tools: tools.map(({ run: _r, ...t }) => t) } }))); w.on('message', (d) => { const m = JSON.parse(d.toString()); if (m.type === 'ready') { wait = 1000; console.log('Verbonden met JARVIS.'); beat = setInterval(() => w.send('{"type":"ping"}'), 25_000); } if (m.type === 'device.call') { const t = tools.find((x) => x.name === m.tool); Promise.resolve().then(() => { if (!t) throw new Error('Onbekende actie.'); return t.run(m.args ?? {}); }).then((v) => w.send(JSON.stringify({ type: 'device.result', id: m.id, ok: true, data: v })), (e) => w.send(JSON.stringify({ type: 'device.result', id: m.id, ok: false, error: errMsg(e) }))); } });
    w.on('error', (e) => console.error(errMsg(e))); w.on('close', (n) => { clearInterval(beat); if (n === 4001) { console.error('Deze koppeling is ingetrokken.'); process.exit(1); } setTimeout(go, wait); wait = Math.min(60_000, wait * 2); }); }; go(); return null;
}
void [exec, matchApp];
