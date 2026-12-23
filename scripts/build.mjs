// Bundles JARVIS into dist/. Usage: node scripts/build.mjs [--dashboard] [--no-dashboard] [--out <dir>]
import { build } from 'esbuild';
import { chmodSync, cpSync, existsSync, mkdirSync, readFileSync, rmSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { execFileSync } from 'node:child_process';

const root = resolve(dirname(fileURLToPath(import.meta.url)), '..'), argv = process.argv.slice(2);
const out = resolve(argv.includes('--out') ? argv[argv.indexOf('--out') + 1] : join(root, 'dist'));
const only = argv.includes('--dashboard'), skip = argv.includes('--no-dashboard');
const version = JSON.parse(readFileSync(join(root, 'package.json'), 'utf8')).version;
if (!readFileSync(join(root, 'core/src/config.ts'), 'utf8').includes(`VERSION = '${version}'`)) throw new Error(`Versie in core/src/config.ts wijkt af van package.json (${version}).`);

mkdirSync(out, { recursive: true });
if (!skip) {
  const { buildDashboard } = await import('../dashboard/build.mjs');
  rmSync(join(out, 'dashboard'), { recursive: true, force: true }); await buildDashboard(join(out, 'dashboard'));
}
if (!only) {
  // Packages with native parts stay outside the bundle; sherpa-onnx is loaded only when offline speech is used.
  const common = { bundle: true, platform: 'node', target: 'node22.18', format: 'esm', legalComments: 'linked', logLevel: 'warning', charset: 'utf8', external: ['ssh2', 'sherpa-onnx-node', 'bufferutil', 'utf-8-validate'],
    banner: { js: "import { createRequire as __cr } from 'node:module'; const require = __cr(import.meta.url);" } };
  await Promise.all([
    build({ ...common, entryPoints: [join(root, 'core/src/main.ts')], outfile: join(out, 'jarvis.mjs'), banner: { js: '#!/usr/bin/env node\n' + common.banner.js } }),
    build({ ...common, entryPoints: [join(root, 'core/src/skills/worker.ts')], outfile: join(out, 'skill-worker.mjs') }),
    build({ ...common, entryPoints: [join(root, 'core/src/voice/child.ts')], outfile: join(out, 'voice-worker.mjs') }),
  ]);
  chmodSync(join(out, 'jarvis.mjs'), 0o755);
  execFileSync(process.execPath, [join(root, 'scripts/market.mjs')], { cwd: root, stdio: 'inherit' });
  for (const [from, to] of [['skills', 'skills'], ['marketplace', 'marketplace']]) { rmSync(join(out, to), { recursive: true, force: true }); cpSync(join(root, from), join(out, to), { recursive: true, filter: (p) => !/[\\/]marketplace[\\/]src([\\/]|$)/.test(p) }); }
  if (!existsSync(join(out, 'marketplace/index.json'))) throw new Error('marketplace/index.json ontbreekt.');
}
console.log(`Klaar: ${out} (versie ${version})`);
