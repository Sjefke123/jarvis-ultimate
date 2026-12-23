import { existsSync, readFileSync, writeFileSync } from 'node:fs';
import { hostname } from 'node:os';
import { join, resolve } from 'node:path';
import { createInterface } from 'node:readline';
import { Core, defaultDataDir } from './core.ts';
import { VERSION } from './config.ts';
import { addresses, certificate, serve } from './api/api.ts';
import { errMsg } from './lib/util.ts';
import { needsPassword, restoreFiles, unpack } from './maintenance/backup.ts';
import { appRoot, rollbackTo } from './maintenance/maintenance.ts';
import { runNode } from './api/node.ts';

const argv = process.argv.slice(2), cmd = argv[0] && !argv[0].startsWith('-') ? argv.shift()! : 'serve', rest: string[] = [], opt: Record<string, string> = {};
for (let i = 0; i < argv.length; i++) { if (argv[i].startsWith('--')) { const [n, v] = argv[i].slice(2).split('='); opt[n] = v ?? (argv[i + 1] && !argv[i + 1].startsWith('--') ? argv[++i] : 'ja'); } else rest.push(argv[i]); }
const dataDir = resolve(opt.data ?? defaultDataDir());
const HELP = `JARVIS ${VERSION}

  jarvis serve [--port 7700] [--host 127.0.0.1]   starten
  jarvis doctor                                   controleren
  jarvis selftest                                 zelftest (ook gebruikt vóór een update)
  jarvis backup [bestand]                         back-up maken (met bestand: met wachtwoord, voor een andere computer)
  jarvis restore <bestand>                        back-up terugzetten (stop JARVIS eerst)
  jarvis update | rollback                        bijwerken of vorige versie terugzetten
  jarvis reset-password                           nieuw wachtwoord instellen
  jarvis pair                                     koppelcode voor een telefoon of computer (JARVIS moet draaien)
  jarvis node --url https://… --code 12345678 --fp …   deze computer koppelen als bestuurbaar apparaat
  Overal: --data <map>`;
/** Reads a password without showing it; never from the command line, where other users could see it. */
function secret(q: string): Promise<string> { if (process.env.JARVIS_PASSWORD) return Promise.resolve(process.env.JARVIS_PASSWORD); return new Promise((ok) => { const rl = createInterface({ input: process.stdin, output: process.stdout, terminal: process.stdin.isTTY }); process.stdout.write(q); (rl as any)._writeToOutput = () => undefined; rl.question('', (a) => { rl.close(); process.stdout.write('\n'); ok(a); }); }); }
async function live(path: string, body: any = {}): Promise<any> { const f = join(dataDir, 'run.json'); if (!existsSync(f)) throw new Error('JARVIS draait niet.'); const r = JSON.parse(readFileSync(f, 'utf8')); const x = await fetch(`http://127.0.0.1:${r.port}${path}`, { method: 'POST', headers: { authorization: `Bearer ${r.token}`, 'content-type': 'application/json' }, body: JSON.stringify(body) }).catch(() => { throw new Error('JARVIS draait niet.'); }); const j: any = await x.json(); if (!x.ok) throw new Error(j.error); return j; }

async function main(): Promise<number | null> {
  switch (cmd) {
    case 'serve': {
      // The command line on this computer talks to the running service with a token that only this user can read.
      if (!process.env.JARVIS_LOCAL_TOKEN) process.env.JARVIS_LOCAL_TOKEN = (await import('node:crypto')).randomBytes(32).toString('base64url');
      const k = new Core(dataDir), s = await serve(k, { port: opt.port ? Number(opt.port) : undefined, host: opt.host }); k.start(); const run = join(dataDir, 'run.json'); writeFileSync(run, JSON.stringify({ pid: process.pid, port: s.port, token: process.env.JARVIS_LOCAL_TOKEN }), { mode: 0o600 });
      const host = opt.host ?? k.settings.all.network.host; k.log.info(`JARVIS ${VERSION} draait op http://127.0.0.1:${s.port}`); if (!['127.0.0.1', 'localhost'].includes(host)) for (const a of addresses()) k.log.info(`In je netwerk: https://${a}:${s.port}`); if (!k.auth.hasOwner()) console.log(`Eerste keer instellen vanaf een ander apparaat: code ${k.auth.setupCode}`);
      const port = (process as any).parentPort; port?.postMessage?.({ type: 'ready', port: s.port, fingerprint: s.fp }); process.send?.({ type: 'ready', port: s.port, fingerprint: s.fp });
      let stopping = false; const stop = (code: number): void => { if (stopping) return; stopping = true; setTimeout(() => process.exit(code), 8000).unref(); void s.close().then(() => k.close()).finally(() => process.exit(code)); }; process.on('SIGINT', () => stop(0)); process.on('SIGTERM', () => stop(0)); port?.on?.('message', (m: any) => { if (m?.data?.type === 'stop') stop(0); });
      process.on('unhandledRejection', (e) => k.log.error('Niet-afgehandelde fout', e)); process.on('uncaughtException', (e) => { k.log.error('Onverwachte fout', e); stop(1); }); return null;
    }
    case 'doctor': case 'selftest': {
      const k = new Core(dataDir, { quiet: true }); try { const h = await k.maintenance.health(), strict = cmd === 'selftest' ? ['db', 'kluis', 'audit', 'zandbak', 'skills'] : []; for (const i of h.items) console.log(`${i.level === 'goed' ? '✓' : i.level === 'let op' ? '!' : '✗'} ${i.name}: ${i.text}${i.fix && i.level !== 'goed' ? ` → ${i.fix}` : ''}`);
        if (cmd === 'selftest') { const s = await serve(k, { port: 0, host: '127.0.0.1' }), r = await fetch(`http://127.0.0.1:${s.port}/api/hello`), j: any = await r.json(); await s.close(); if (j.app !== 'jarvis') throw new Error('De API antwoordt niet.'); console.log('✓ API: antwoordt'); return h.items.some((i) => strict.includes(i.id) && !i.ok) ? 1 : 0; } return h.ok ? 0 : 1; } finally { await k.close(); }
    }
    case 'backup': { const k = new Core(dataDir, { quiet: true }); try { if (rest[0]) { const p = await secret('Wachtwoord voor deze back-up: '); writeFileSync(rest[0], k.maintenance.export(p), { mode: 0o600 }); console.log(`Back-up opgeslagen: ${resolve(rest[0])}`); } else { const b = await k.maintenance.backup('handmatig'); console.log(`Back-up opgeslagen en gecontroleerd: ${b.path} (${b.size})`); } return 0; } finally { await k.close(); } }
    case 'restore': { if (!rest[0]) throw new Error('Geef het back-upbestand op.'); if (await live('/api/maintenance/health').then(() => true, () => false)) throw new Error('Stop JARVIS eerst.'); const b = readFileSync(rest[0]); let key: Buffer | string; if (needsPassword(b)) key = await secret('Wachtwoord van de back-up: '); else { const f = join(dataDir, 'vault.key'); if (!existsSync(f)) throw new Error('Deze back-up hoort bij de sleutel van de oude installatie en die ontbreekt hier.'); key = Buffer.from(readFileSync(f, 'utf8').trim(), 'base64'); } console.log(`Teruggezet. De vorige gegevens staan in ${restoreFiles(dataDir, unpack(b, key))}`); return 0; }
    case 'update': { const r = await live('/api/maintenance/update'); console.log(`Bijwerken gestart (taak ${r.task}). JARVIS start daarna opnieuw.`); return 0; }
    case 'rollback': { const root = appRoot(); if (!root) throw new Error('Dit is geen installatie met versies.'); console.log(`Versie ${rollbackTo(root)} is weer actief. Start JARVIS opnieuw.`); return 0; }
    case 'reset-password': { const p = await secret('Nieuw wachtwoord: '); const k = new Core(dataDir, { quiet: true }); try { k.auth.resetPassword(p); console.log('Wachtwoord gewijzigd. Alle apparaten zijn uitgelogd.'); return 0; } finally { await k.close(); } }
    case 'pair': { const r = await live('/api/pair/start'); console.log(`Koppelcode: ${r.code} (10 minuten geldig)\n${r.link}${r.hint ? `\n${r.hint}` : ''}`); return 0; }
    case 'fingerprint': { const k = new Core(dataDir, { quiet: true }); console.log(certificate(k).fp); await k.close(); return 0; }
    case 'node': return runNode({ url: opt.url, code: opt.code, fp: opt.fp, name: opt.name ?? hostname(), dataDir });
    case 'version': console.log(VERSION); return 0; default: console.log(HELP); return cmd === 'help' ? 0 : 2;
  }
}
main().then((c) => { if (c !== null) process.exit(c); }, (e) => { console.error(errMsg(e)); process.exit(1); });
