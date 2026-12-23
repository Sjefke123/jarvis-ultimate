// Checks a packaged app (its debug options are switched off on purpose, so this looks from the outside).
// Usage: node test/packaged.mjs <path to program>
import { spawn } from 'node:child_process';
import { mkdtempSync, readFileSync, readdirSync, rmSync, existsSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';

const tmp = mkdtempSync(join(tmpdir(), 'jarvis-pkg-')), port = '7792', url = `http://127.0.0.1:${port}`, win = process.platform === 'win32';
const hello = async () => { try { return (await (await fetch(url + '/api/hello', { signal: AbortSignal.timeout(2000) })).json()).app === 'jarvis'; } catch { return false; } }, until = async (fn, t) => { for (const e = Date.now() + 60_000; Date.now() < e;) { if (await fn()) { console.log('✓', t); return; } await new Promise((r) => setTimeout(r, 300)); } const l = join(tmp, 'profile/core.log'); if (existsSync(l)) console.error(readFileSync(l, 'utf8').slice(-3000)); throw new Error('Te laat: ' + t); };
const app = spawn(process.argv[2], !win && process.getuid() === 0 ? ['--no-sandbox'] : [], { env: { ...process.env, JARVIS_DATA: join(tmp, 'data'), JARVIS_DESKTOP_PROFILE: join(tmp, 'profile'), JARVIS_PORT: port }, stdio: 'inherit' });
let code = 0; try {
  await until(hello, 'kern draait vanuit het pakket');
  const page = await fetch(url); if (page.status !== 200 || !(await page.text()).includes('<')) throw new Error('Dashboard ontbreekt.'); console.log('✓ dashboard zit in het pakket');
  if (win && !readdirSync(join(tmp, 'profile')).includes('master.key')) throw new Error('Kluissleutel is niet door Windows beveiligd.');
  if (win) spawn('taskkill', ['/pid', String(app.pid)]); else app.kill('SIGTERM'); if (win) setTimeout(() => spawn('taskkill', ['/pid', String(app.pid), '/t', '/f']), 10_000).unref();
  await until(async () => !(await hello()), 'afgesloten');
} catch (e) { console.error(e.message); code = 1; app.kill('SIGKILL'); }
setTimeout(() => { try { rmSync(tmp, { recursive: true, force: true }); } catch { /* still in use */ } process.exit(code); }, 1500);
