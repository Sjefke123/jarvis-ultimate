import { app, safeStorage, utilityProcess } from 'electron';
import { randomBytes } from 'node:crypto';
import { EventEmitter } from 'node:events';
import { appendFileSync, existsSync, mkdirSync, readFileSync, renameSync, statSync, writeFileSync } from 'node:fs';
import { homedir } from 'node:os';
import { join } from 'node:path';

const RESTART = 75, DEFAULT_PORT = 7700;
/** The same folder as the core uses by itself, so that program and command line share one JARVIS. */
export const dataDir = process.env.JARVIS_DATA || (process.platform === 'win32' ? join(process.env.LOCALAPPDATA || join(homedir(), 'AppData', 'Local'), 'Jarvis') : process.platform === 'darwin' ? join(homedir(), 'Library', 'Application Support', 'Jarvis') : join(process.env.XDG_DATA_HOME || join(homedir(), '.local', 'share'), 'jarvis'));

/** Is there already a JARVIS on this port, for example installed as a service? */
export async function hello(url) { try { const r = await fetch(`${url}/api/hello`, { signal: AbortSignal.timeout(1500) }), j = await r.json(); return j?.app === 'jarvis' ? j : null; } catch { return null; } }

/** The vault key, locked with the key store of the operating system. Null means: let the core use its own key file. */
function masterKey() {
  const file = join(app.getPath('userData'), 'master.key'), safe = safeStorage.isEncryptionAvailable() && (process.platform !== 'linux' || safeStorage.getSelectedStorageBackend() !== 'basic_text');
  if (existsSync(join(dataDir, 'vault.key'))) return null;
  if (existsSync(file)) { if (!safe) throw new Error('De sleutelopslag van je systeem is niet beschikbaar. Ontgrendel je sleutelbos (of meld je opnieuw aan) en start JARVIS nog een keer.'); try { return safeStorage.decryptString(readFileSync(file)); } catch { throw new Error('De kluissleutel kan niet worden ontgrendeld met de sleutelopslag van dit systeem. Je gegevens zijn niet veranderd. Zet zo nodig een geëxporteerde back-up terug.'); } }
  // Existing data without a known key: the core explains what is wrong instead of starting with a wrong key.
  if (!safe || existsSync(join(dataDir, 'jarvis.db'))) return null;
  const k = randomBytes(32).toString('base64'); mkdirSync(app.getPath('userData'), { recursive: true }); writeFileSync(file, safeStorage.encryptString(k), { mode: 0o600 }); return k;
}

/** Runs the core in its own process and starts it again after a crash. Events: ready(url), down, failed(text). */
export class CoreProcess extends EventEmitter {
  token = randomBytes(32).toString('base64url'); url = ''; own = true; #child = null; #stopping = false; #fails = 0; #tail = ''; #timer = null; #last = {};
  constructor(entry) { super(); this.entry = entry; }
  async start() {
    const there = await hello(`http://127.0.0.1:${process.env.JARVIS_PORT || DEFAULT_PORT}`); if (there) { this.own = false; this.url = `http://127.0.0.1:${process.env.JARVIS_PORT || DEFAULT_PORT}`; this.emit('ready', this.url); return; }
    mkdirSync(dataDir, { recursive: true, mode: 0o700 }); this.#spawn(masterKey());
  }
  #log(t) { this.#tail = (this.#tail + t).slice(-4000); try { const f = join(app.getPath('userData'), 'core.log'); if (existsSync(f) && statSync(f).size > 2 << 20) renameSync(f, f + '.old'); appendFileSync(f, t, { mode: 0o600 }); } catch { /* no disk space */ } }
  #spawn(key) {
    const t0 = Date.now(), args = ['serve', '--data', dataDir, ...(process.env.JARVIS_PORT ? ['--port', process.env.JARVIS_PORT] : [])], env = { ...process.env, ...this.#last, JARVIS_DATA: dataDir, JARVIS_LOCAL_TOKEN: this.token, JARVIS_DESKTOP: app.getVersion(), ...(key ? { JARVIS_MASTER_KEY: key } : {}) }; let ready = false; this.#tail = '';
    const c = this.#child = utilityProcess.fork(this.entry, args, { env, stdio: 'pipe', serviceName: 'JARVIS Core', cwd: dataDir }), up = (port) => { if (ready || !(port > 0 && port < 65536)) return; ready = true; this.url = `http://127.0.0.1:${port}`; this.emit('ready', this.url); };
    c.stdout?.on('data', (d) => { this.#log(String(d)); }); c.stderr?.on('data', (d) => this.#log(String(d))); c.on('message', (m) => { if (m?.type === 'ready') up(Number(m.port)); });
    c.on('exit', (code) => {
      if (this.#child !== c) return; this.#child = null; if (this.#stopping) { this.emit('stopped'); return; } this.emit('down');
      if (code === RESTART) { this.#fails = 0; this.#last = {}; this.#spawnSafe(); return; }
      this.#fails = Date.now() - t0 > 120_000 ? 1 : this.#fails + 1; this.#last = { JARVIS_LAST_EXIT: String(code) };
      if (this.#fails >= 5) { this.emit('failed', this.#tail.trim().split('\n').slice(-8).join('\n') || `De kern stopte met code ${code}.`); return; } this.#timer = setTimeout(() => this.#spawnSafe(), Math.min(15_000, 500 * 2 ** this.#fails));
    });
  }
  /** Reads the key again, because restoring a backup can put a key file in place. */
  #spawnSafe() { try { this.#spawn(masterKey()); } catch (e) { this.emit('failed', e.message); } }
  retry() { this.#fails = 0; if (!this.#child) this.#spawnSafe(); }
  async login() { if (!this.own || !this.url) return null; const r = await fetch(`${this.url}/api/local-login`, { method: 'POST', headers: { 'x-jarvis-local': this.token, 'content-type': 'application/json' }, body: '{}' }); return r.ok ? r.json() : null; }
  stop() { this.#stopping = true; clearTimeout(this.#timer); const c = this.#child; if (!c) return Promise.resolve(); return new Promise((ok) => { const t = setTimeout(() => { c.kill(); ok(); }, 8000); this.once('stopped', () => { clearTimeout(t); ok(); }); c.postMessage({ type: 'stop' }); }); }
}
