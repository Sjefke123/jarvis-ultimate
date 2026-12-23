// Builds marketplace/index.json and one checked bundle per skill from skills/ and marketplace/src/.
import { createHash } from 'node:crypto';
import { existsSync, mkdirSync, readdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = fileURLToPath(new URL('..', import.meta.url)), out = join(root, 'marketplace', 'bundles');
rmSync(out, { recursive: true, force: true }); mkdirSync(out, { recursive: true });
const skills = [];
for (const [dir, builtin] of [['skills', true], ['marketplace/src', false]]) for (const id of readdirSync(join(root, dir)).sort()) {
  const p = (f) => join(root, dir, id, f); if (!existsSync(p('skill.json'))) continue;
  const b = { manifest: JSON.parse(readFileSync(p('skill.json'), 'utf8')), code: readFileSync(p('main.js'), 'utf8'), docs: readFileSync(p('SKILL.md'), 'utf8'), tests: JSON.parse(readFileSync(p('tests.json'), 'utf8')) };
  const sha256 = createHash('sha256').update(JSON.stringify(b)).digest('hex'), m = b.manifest;
  writeFileSync(join(out, `${id}.json`), JSON.stringify({ format: 'jarvis-skill/1', sha256, ...b }));
  skills.push({ id, name: m.name, description: m.description, category: m.category, version: m.version, author: m.author, icon: m.icon, permissions: m.permissions, hosts: m.hosts, builtin, file: `bundles/${id}.json`, sha256 });
}
writeFileSync(join(root, 'marketplace', 'index.json'), JSON.stringify({ format: 'jarvis-marketplace/1', name: 'JARVIS', skills }, null, 1) + '\n');
console.log(`Marktplaats: ${skills.length} skills`);
