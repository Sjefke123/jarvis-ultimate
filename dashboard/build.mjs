// Builds the dashboard into one folder of static files. Usable from scripts/build.mjs or directly: node dashboard/build.mjs [folder]
import { build } from 'esbuild';
import { createHash } from 'node:crypto';
import { cpSync, mkdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { createRequire } from 'node:module';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const here = dirname(fileURLToPath(import.meta.url)), require = createRequire(import.meta.url);
export async function buildDashboard(outDir = join(here, '..', 'dist', 'dashboard'), { minify = true } = {}) {
  rmSync(outDir, { recursive: true, force: true }); mkdirSync(join(outDir, 'fonts'), { recursive: true });
  const common = { bundle: true, minify, target: ['es2022'], legalComments: 'none', logLevel: 'warning' };
  await Promise.all([
    build({ ...common, entryPoints: [join(here, 'src/main.tsx')], outfile: join(outDir, 'app.js'), format: 'esm', jsx: 'automatic', jsxImportSource: 'preact', define: { 'process.env.NODE_ENV': '"production"' } }),
    build({ ...common, entryPoints: [join(here, 'src/mic-worklet.js')], outfile: join(outDir, 'mic-worklet.js'), format: 'esm' }),
    build({ ...common, entryPoints: [join(here, 'src/app.css')], outfile: join(outDir, 'app.css'), external: ['*.woff2'] }),
  ]);
  const font = (pkg, file, to) => cpSync(join(dirname(require.resolve(`${pkg}/package.json`)), 'files', file), join(outDir, 'fonts', to));
  font('@fontsource-variable/inter', 'inter-latin-wght-normal.woff2', 'inter.woff2'); font('@fontsource-variable/inter', 'inter-latin-ext-wght-normal.woff2', 'inter-ext.woff2'); font('@fontsource-variable/jetbrains-mono', 'jetbrains-mono-latin-wght-normal.woff2', 'mono.woff2');
  cpSync(join(here, 'public'), outDir, { recursive: true });
  const v = (f) => `${f}?v=${createHash('sha256').update(readFileSync(join(outDir, f))).digest('hex').slice(0, 10)}`;
  writeFileSync(join(outDir, 'index.html'), readFileSync(join(here, 'src/index.html'), 'utf8').replace('app.css', v('app.css')).replace('app.js', v('app.js')));
  return outDir;
}
if (process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url)) console.log(`Dashboard gebouwd in ${await buildDashboard(process.argv[2] ? resolve(process.argv[2]) : undefined)}`);
