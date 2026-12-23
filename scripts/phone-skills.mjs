// Puts the skill checks, the sandbox start code and the skills that work on a phone into the Android app.
import { build } from 'esbuild';
import { existsSync, mkdirSync, readdirSync, readFileSync, writeFileSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { PRELUDE } from '../core/src/skills/prelude.ts';
import { API_PHONE, MANIFEST, PHONE_PERMISSIONS, TESTS } from '../core/src/skills/prompts.ts';
import { PERMISSIONS } from '../core/src/security/permissions.ts';
import { CATEGORIES } from '../core/src/skills/types.ts';

const root = resolve(dirname(fileURLToPath(import.meta.url)), '..'), out = join(root, 'android/app/src/main/assets/skills'); mkdirSync(out, { recursive: true });
// The checks never touch files or the network; whatever Node part is imported on the way is left out.
const pure = { name: 'pure', setup(b) {
  b.onResolve({ filter: /^node:/ }, (a) => ({ path: a.path, namespace: 'none', sideEffects: false })); b.onLoad({ filter: /.*/, namespace: 'none' }, () => ({ contents: 'module.exports = {}', loader: 'js' }));
  b.onResolve({ filter: /^\.{1,2}\// }, (a) => ({ path: join(a.resolveDir, a.path), sideEffects: a.importer.endsWith('phone.ts') || !a.importer ? undefined : false }));
} };
const r = await build({ entryPoints: [join(root, 'core/src/skills/phone.ts')], bundle: true, format: 'iife', target: 'es2020', write: false, metafile: true, plugins: [pure], legalComments: 'none', charset: 'utf8', logLevel: 'warning' });
const engine = r.outputFiles[0].text, node = Object.entries(Object.values(r.metafile.outputs)[0].inputs).filter(([k, v]) => k.startsWith('none:') && v.bytesInOutput > 0).map(([k]) => k); if (node.length) throw new Error(`De telefooncontroles gebruiken een onderdeel van Node: ${node.join(', ')}`);
writeFileSync(join(out, 'engine.js'), engine); writeFileSync(join(out, 'prelude.js'), PRELUDE);
writeFileSync(join(out, 'prompts.json'), JSON.stringify({ api: API_PHONE, manifest: MANIFEST, tests: TESTS, categories: CATEGORIES, permissions: PERMISSIONS.filter((p) => PHONE_PERMISSIONS.includes(p.id)).map(({ id, nl, en }) => ({ id, nl, en })) }));
const read = (d, builtin) => readdirSync(join(root, d)).filter((n) => existsSync(join(root, d, n, 'skill.json'))).map((n) => { const f = (x) => join(root, d, n, x); return { builtin, manifest: JSON.parse(readFileSync(f('skill.json'), 'utf8')), code: readFileSync(f('main.js'), 'utf8'), docs: existsSync(f('SKILL.md')) ? readFileSync(f('SKILL.md'), 'utf8') : '', tests: existsSync(f('tests.json')) ? JSON.parse(readFileSync(f('tests.json'), 'utf8')) : [] }; });
const all = [...read('skills', true), ...read('marketplace/src', false)].filter((b) => b.manifest.permissions.every((p) => PHONE_PERMISSIONS.includes(p)));
writeFileSync(join(out, 'bundled.json'), JSON.stringify(all)); console.log(`Skills voor de telefoon: ${all.length} (${all.filter((x) => x.builtin).length} meteen aanwezig)`);
