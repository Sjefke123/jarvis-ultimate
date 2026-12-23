// Starts the active version of JARVIS and keeps it running. Lives next to versions/ so that an update never replaces it while in use.
// A freshly updated version is on probation: when it crashes before it has run long enough, the previous version comes back by itself.
import { spawn } from 'node:child_process';
import { appendFileSync, existsSync, readFileSync, readdirSync, renameSync, rmSync, statSync, symlinkSync, writeFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = dirname(fileURLToPath(import.meta.url)), f = (n) => join(root, n), RESTART = 75;
const read = (n) => { try { return readFileSync(f(n), 'utf8').trim(); } catch { return ''; } };
const PROBATION = Number(process.env.JARVIS_PROBATION_MS) || 45_000;
const say = (t) => { console.error(`[launcher] ${t}`); try { if (existsSync(f('launcher.log')) && statSync(f('launcher.log')).size > 1 << 20) renameSync(f('launcher.log'), f('launcher.old.log')); appendFileSync(f('launcher.log'), `${new Date().toISOString()} ${t}\n`); } catch { /* read-only folder */ } };
const entry = (v) => join(root, 'versions', v, 'dist', 'jarvis.mjs');
const cmp = (a, b) => { const x = a.split('.').map(Number), y = b.split('.').map(Number); return x[0] - y[0] || x[1] - y[1] || x[2] - y[2]; };
const versions = () => { try { return readdirSync(f('versions')).filter((v) => /^\d+\.\d+\.\d+$/.test(v) && existsSync(entry(v))).sort(cmp); } catch { return []; } };
const activate = (v) => { writeFileSync(f('current.tmp'), v + '\n'); renameSync(f('current.tmp'), f('current.txt')); if (process.platform !== 'win32') try { rmSync(f('current.new'), { force: true }); symlinkSync(join('versions', v), f('current.new')); renameSync(f('current.new'), f('current')); } catch { /* the text file is leading */ } };

function active() {
  const v = read('current.txt'); if (v && existsSync(entry(v))) return v;
  const last = versions().at(-1); if (!last) { console.error('Er is geen versie van JARVIS geïnstalleerd in ' + root); process.exit(1); }
  say(`Versie ${v || '(geen)'} ontbreekt, ${last} wordt gebruikt.`); activate(last); return last;
}
function rollback(bad) {
  const prev = read('previous.txt'), all = versions().filter((v) => v !== bad), v = all.includes(prev) ? prev : all.filter((x) => cmp(x, bad) < 0).at(-1);
  rmSync(f('probation.txt'), { force: true }); if (!v) return false;
  activate(v); writeFileSync(f('failed.txt'), `${bad}\n`); say(`Versie ${bad} startte niet goed. Terug naar ${v}.`); return true;
}

const args = process.argv.slice(2), serve = !args.length || args[0] === 'serve';
let child = null, stopping = false, wait = 0;
for (const s of ['SIGTERM', 'SIGINT', 'SIGHUP']) process.on(s, () => { stopping = true; child?.kill(s === 'SIGHUP' ? 'SIGTERM' : s); if (!child) process.exit(0); });

const once = (v, env) => new Promise((done) => {
  child = spawn(process.execPath, ['--disable-warning=ExperimentalWarning', entry(v), ...(args.length ? args : ['serve'])], { stdio: 'inherit', env: { ...process.env, ...env } });
  const t = serve && read('probation.txt') === v ? setTimeout(() => { rmSync(f('probation.txt'), { force: true }); say(`Versie ${v} werkt goed.`); }, PROBATION) : null;
  child.on('error', (e) => { say(e.message); clearTimeout(t); done({ code: 1, signal: null }); }); child.on('exit', (code, signal) => { clearTimeout(t); child = null; done({ code, signal }); });
});

if (!serve) { const r = await once(active(), {}); process.exit(r.code ?? 1); }
for (let last = {}; ;) {
  const v = active(), t0 = Date.now(), r = await once(v, last); if (stopping) process.exit(0); if (r.code === 0) process.exit(0);
  if (r.code === RESTART) { last = {}; wait = 0; continue; }
  if (read('probation.txt') === v && rollback(v)) { last = { JARVIS_LAST_EXIT: String(r.code ?? 137), JARVIS_ROLLED_BACK_FROM: v }; continue; }
  // Reported to the core, which records it for the health check.
  last = { JARVIS_LAST_EXIT: String(r.code ?? 137) }; wait = Date.now() - t0 > 120_000 ? 1 : Math.min(60, Math.max(1, wait * 2)); say(`JARVIS stopte onverwacht (${r.code ?? r.signal}). Nieuwe start over ${wait} s.`); await new Promise((ok) => setTimeout(ok, wait * 1000)); if (stopping) process.exit(0);
}
