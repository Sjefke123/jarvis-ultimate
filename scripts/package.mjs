// Makes release/jarvis-core-<v>.tgz (dist + production packages + launcher), latest.json and checksums.
// Usage: node scripts/package.mjs [--out release] [--no-build] [--platforms linux-x64,linux-arm64,win-x64|none] [--notes <file>] [--stage-only <dir>]
import { createHash } from 'node:crypto';
import { cpSync, createReadStream, existsSync, mkdirSync, readFileSync, readdirSync, rmSync, statSync, writeFileSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { execFileSync } from 'node:child_process';
import { pipeline } from 'node:stream/promises';

const root = resolve(dirname(fileURLToPath(import.meta.url)), '..'), argv = process.argv.slice(2), opt = (n, d) => (argv.includes(n) ? argv[argv.indexOf(n) + 1] : d);
const pkg = JSON.parse(readFileSync(join(root, 'package.json'), 'utf8')), lock = JSON.parse(readFileSync(join(root, 'package-lock.json'), 'utf8')), v = pkg.version;
const out = resolve(root, opt('--out', 'release')), only = opt('--stage-only', ''), stage = only ? resolve(only) : join(out, `.stage-${v}`), cache = join(root, 'node_modules', '.cache', 'jarvis-package');
const platforms = opt('--platforms', 'linux-x64,linux-arm64,win-x64').split(',').filter((x) => x && x !== 'none');
const run = (c, a, cwd = root) => execFileSync(c, a, { cwd, stdio: 'inherit' });
if (!argv.includes('--no-build')) run(process.execPath, [join(root, 'scripts/build.mjs')]);
for (const f of ['jarvis.mjs', 'skill-worker.mjs', 'voice-worker.mjs', 'dashboard/index.html', 'dashboard/app.js', 'skills', 'marketplace/index.json']) if (!existsSync(join(root, 'dist', f))) throw new Error(`dist/${f} ontbreekt. Voer eerst npm run build uit.`);
rmSync(stage, { recursive: true, force: true }); mkdirSync(join(stage, 'node_modules'), { recursive: true }); mkdirSync(cache, { recursive: true });
cpSync(join(root, 'dist'), join(stage, 'dist'), { recursive: true });

/** Fetches a package of the lockfile and checks its integrity hash; nothing from the package is executed. */
async function add(name) {
  const l = lock.packages[`node_modules/${name}`]; if (!l?.integrity) throw new Error(`${name} staat niet in package-lock.json.`);
  const file = join(cache, `${name}-${l.version}.tgz`), [algo, want] = [l.integrity.slice(0, l.integrity.indexOf('-')), l.integrity.slice(l.integrity.indexOf('-') + 1)], good = () => existsSync(file) && createHash(algo).update(readFileSync(file)).digest('base64') === want;
  if (!good()) { run('curl', ['-fsSL', '--retry', '3', '-o', file, l.resolved]); if (!good()) { rmSync(file, { force: true }); throw new Error(`Het controlegetal van ${name} klopt niet.`); } }
  const dir = join(stage, 'node_modules', name); mkdirSync(dir, { recursive: true }); run('tar', ['-xzf', file, '-C', dir, '--strip-components=1']); return l;
}
// ssh2 works without its optional native parts, so the package is the same on every system.
const queue = ['ssh2'], seen = new Set(), manifest = {}; while (queue.length) { const n = queue.shift(); if (seen.has(n)) continue; seen.add(n); const l = await add(n); if (n === 'ssh2') manifest[n] = l.version; queue.push(...Object.keys(l.dependencies ?? {})); }
if (platforms.length) { manifest['sherpa-onnx-node'] = (await add('sherpa-onnx-node')).version; for (const p of platforms) await add(`sherpa-onnx-${p}`); }
for (const n of readdirSync(join(stage, 'node_modules'))) for (const d of ['test', 'tests', 'examples', '.github']) rmSync(join(stage, 'node_modules', n, d), { recursive: true, force: true });
writeFileSync(join(stage, 'package.json'), JSON.stringify({ name: pkg.name, version: v, type: 'module', private: true, license: pkg.license, bin: { jarvis: 'dist/jarvis.mjs' }, dependencies: manifest }, null, 2) + '\n');
cpSync(join(root, 'scripts/launcher.mjs'), join(stage, 'launcher.mjs')); if (existsSync(join(root, 'LICENSE'))) cpSync(join(root, 'LICENSE'), join(stage, 'LICENSE'));
if (only) { console.log(`Klaar: ${stage}`); process.exit(0); }

const file = `jarvis-core-${v}.tgz`; rmSync(join(out, file), { force: true }); run('tar', ['-czf', join(out, file), '-C', stage, ...readdirSync(stage)]); rmSync(stage, { recursive: true, force: true });
const hash = createHash('sha256'); await pipeline(createReadStream(join(out, file)), hash); const sha256 = hash.digest('hex');
const notes = opt('--notes', ''); writeFileSync(join(out, 'latest.json'), JSON.stringify({ version: v, notes: notes ? readFileSync(notes, 'utf8').trim() : '', core: { file, sha256, size: statSync(join(out, file)).size } }, null, 2) + '\n');
for (const f of ['install.sh', 'install.ps1']) if (existsSync(join(root, f))) cpSync(join(root, f), join(out, f));
console.log(`Klaar: ${join(out, file)} (${(statSync(join(out, file)).size / 1048576).toFixed(1)} MB)\nsha256 ${sha256}`);
