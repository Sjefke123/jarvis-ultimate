// Starts the real desktop app and checks login, isolation, crash recovery and closing. Run under a display: xvfb-run -a npm test
import { createRequire } from 'node:module';
import { existsSync, mkdtempSync, readFileSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { execFileSync } from 'node:child_process';
import assert from 'node:assert/strict';

const root = join(dirname(fileURLToPath(import.meta.url)), '..'); let pw; for (const from of [import.meta.url, join(execFileSync('npm', ['root', '-g'], { encoding: 'utf8', shell: process.platform === 'win32' }).trim(), 'x.js')]) try { pw = createRequire(from)('playwright'); break; } catch { /* next place */ }
if (!pw) throw new Error('Playwright is nodig voor deze test: npm i -g playwright');
const { _electron } = pw, tmp = mkdtempSync(join(tmpdir(), 'jarvis-desk-')), packaged = process.env.JARVIS_APP, port = process.env.JARVIS_PORT || '7791';
const exe = packaged ?? createRequire(join(root, 'package.json'))('electron'), app = await _electron.launch({ executablePath: exe, args: [...(process.platform === 'linux' && process.getuid() === 0 ? ['--no-sandbox'] : []), ...(packaged ? [] : [root])], env: { ...process.env, JARVIS_DATA: join(tmp, 'data'), JARVIS_DESKTOP_PROFILE: join(tmp, 'profile'), JARVIS_PORT: port }, timeout: 40_000 });
const step = (t) => console.log('✓', t), url = `http://127.0.0.1:${port}`, hello = async () => { try { return (await (await fetch(url + '/api/hello')).json()).app === 'jarvis'; } catch { return false; } }, until = async (fn, t) => { for (const e = Date.now() + 30_000; Date.now() < e;) { if (await fn()) return; await new Promise((r) => setTimeout(r, 200)); } throw new Error('Te laat: ' + t); };
try {
  const w = await app.firstWindow(); await w.waitForURL((u) => u.origin === url, { timeout: 40_000 }); await w.waitForLoadState(); step('kern gestart en venster geladen');
  assert.deepEqual(await w.evaluate(() => [typeof require, typeof process, typeof window.jarvisDesktop]), ['undefined', 'undefined', 'object']); step('pagina heeft geen toegang tot Node');
  assert.equal(await w.evaluate(() => window.jarvisDesktop.login()), null);
  const setup = await fetch(url + '/api/setup', { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify({ name: 'Test', password: 'een-lang-testwachtwoord' }) }); assert.equal(setup.status, 200, await setup.text());
  const login = await w.evaluate(() => window.jarvisDesktop.login()); assert.equal((await fetch(url + '/api/status', { headers: { authorization: `Bearer ${login.token}` } })).status, 200); assert.equal((await fetch(url + '/api/status')).status, 401); step('aanmelden zonder wachtwoord in de app, daarbuiten niet');
  assert.equal((await fetch(url + '/api/local-login', { method: 'POST', headers: { 'x-jarvis-local': 'fout' } })).ok, false); step('verkeerd lokaal token geweigerd');
  await w.evaluate(() => { location.href = 'https://example.invalid/'; }).catch(() => undefined); await new Promise((r) => setTimeout(r, 400)); assert.equal(new URL(w.url()).origin, url); step('venster blijft bij JARVIS');
  const kill = () => app.evaluate(({ app: a }) => { const p = a.getAppMetrics().find((m) => m.name === 'JARVIS Core' || m.serviceName?.includes('JARVIS')); process.kill(p.pid, 'SIGKILL'); return p.pid; }); const pid = await kill(); assert.ok(pid); await until(async () => !(await hello()), 'stoppen'); await until(hello, 'herstart na crash'); await until(async () => new URL(w.url()).origin === url, 'venster terug'); step('kern herstart na een crash');
  if (existsSync(join(tmp, 'profile/master.key'))) { assert.ok(!existsSync(join(tmp, 'data/vault.key'))); assert.ok(readFileSync(join(tmp, 'profile/master.key')).length > 40); step('kluissleutel vergrendeld door het systeem'); } else step('geen sleutelopslag in dit systeem: kluissleutel in eigen bestand');
  await app.evaluate(({ app: a }) => { a.quit(); }).catch(() => undefined); await until(async () => !(await hello()), 'afsluiten'); step('netjes afgesloten');
} finally { await Promise.race([app.close().catch(() => undefined), new Promise((r) => setTimeout(r, 8000))]) /* a browser opened by the link test may keep the pipes open */; rmSync(tmp, { recursive: true, force: true }); }
process.exit(0);
