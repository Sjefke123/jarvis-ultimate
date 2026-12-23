import { getPath } from '../lib/util.ts';
import { hostMatches } from '../security/netguard.ts';
import type { Broker, SandboxResult } from './sandbox.ts';
import type { Manifest, SkillTest } from './types.ts';

const PERM: Record<string, string[]> = { http: ['net.fetch', 'net.local'], 'files.read': ['fs.read'], 'files.list': ['fs.read'], 'files.exists': ['fs.read'], 'files.search': ['fs.read'], 'files.write': ['fs.write'], 'shell.run': ['shell.read', 'shell.exec', 'shell.danger'], 'server.status': ['server.read'], 'server.list': ['server.read'], 'server.logs': ['server.read'], 'server.run': ['server.read', 'server.exec'], 'ai.ask': ['ai.use'], 'memory.search': ['memory.read'], 'memory.save': ['memory.write'], notify: ['notify'], 'system.status': ['system.info'], skill: ['skill.run'] };
export function mockBroker(m: Manifest, k: any): Broker {
  const kv: Record<string, any> = { ...k.store }, files: Record<string, string> = { ...k.files };
  const pick = (list: any[] | undefined, text: string, what: string): any => { const h = (list ?? []).find((x) => !x.match || x.match === '*' || text.includes(x.match)); if (!h) throw new Error(`Geen testantwoord voor ${what}: ${text.slice(0, 200)}`); return h; };
  return async (name, a) => {
    if (PERM[name] && !PERM[name].some((p) => m.permissions.includes(p))) throw new Error(`De skill heeft de permissie ${PERM[name][0]} niet aangevraagd.`);
    switch (name) {
      case 'http': { const u = new URL(a[0].url); if (!m.hosts.some((h) => hostMatches(u.hostname, h))) throw new Error(`Geen netwerktoegang tot ${u.hostname}: die host staat niet in het manifest.`); for (const s of `${a[0].url}${JSON.stringify(a[0].headers ?? {})}${a[0].body ?? ''}`.matchAll(/\{\{secret:(\w+)\}\}/g)) if (!m.secrets?.some((x) => x.name === s[1] && x.hosts.some((h) => hostMatches(u.hostname, h)))) throw new Error(`Geheim ${s[1]} mag niet naar ${u.hostname}.`); const h = pick(k.http, `${a[0].method} ${a[0].url}`, 'webverzoek'); if (h.fail) throw new Error(String(h.fail)); return { status: h.status ?? 200, headers: h.headers ?? {}, text: h.text ?? JSON.stringify(h.json ?? {}) }; }
      case 'files.read': if (!(a[0] in files)) throw new Error(`Bestand niet gevonden: ${a[0]}`); return files[a[0]]; case 'files.exists': return a[0] in files; case 'files.write': files[a[0]] = a[1]; return { path: a[0], size: a[1].length }; case 'files.list': return k.list ?? Object.keys(files).map((n) => ({ name: n, type: 'bestand', size: files[n].length })); case 'files.search': return k.search ?? Object.keys(files).map((path) => ({ path, size: `${files[path].length} B` }));
      case 'shell.run': case 'server.run': { const cmd = name === 'shell.run' ? a[0] : a[1], h = pick(name === 'shell.run' ? k.shell : k.server, cmd, 'opdracht'); return { code: h.code ?? 0, stdout: h.stdout ?? '', stderr: h.stderr ?? '' }; }
      case 'server.list': return k.servers ?? [{ id: 'srv', name: 'Testserver' }]; case 'server.status': if (!k.serverStatus) throw new Error('Geen testantwoord voor serverstatus'); return k.serverStatus; case 'server.logs': return k.serverLogs ?? ''; case 'system.status': return k.system ?? { cpu_percent: 10, geheugen_percent: 40 };
      case 'ai.ask': return Array.isArray(k.ai) ? k.ai.shift() : k.ai ?? 'testantwoord'; case 'memory.search': return k.memory ?? []; case 'memory.save': return 'mem_test'; case 'notify': case 'sleep': return true;
      case 'store.get': return kv[a[0]] ?? null; case 'store.set': kv[a[0]] = a[1]; return true; case 'store.delete': delete kv[a[0]]; return true; case 'store.keys': return Object.keys(kv);
      case 'tool': return pick(k.tool, a[0], 'tool').result; case 'skill': return pick(k.skill, `${a[0]}.${a[1]}`, 'skill').result; default: throw new Error(`Onbekende functie: ${name}`);
    }
  };
}
/** Returns null when the result meets the expectation, otherwise what is wrong. */
export function judge(t: SkillTest, r: SandboxResult): string | null {
  const e = t.expect ?? {}, text = JSON.stringify(r.value ?? null), low = text.toLowerCase();
  if (e.error !== undefined) return r.ok ? `Er werd een fout verwacht met “${e.error}”, maar de actie gaf ${text.slice(0, 200)}.` : r.error!.toLowerCase().includes(e.error.toLowerCase()) ? null : `Andere fout dan verwacht: ${r.error}`;
  if (!r.ok) return `Fout: ${r.error}`; if (e.type && (Array.isArray(r.value) ? 'array' : r.value === null ? 'null' : typeof r.value) !== e.type) return `Verwacht type ${e.type}, kreeg ${text.slice(0, 200)}.`;
  for (const c of e.contains ?? []) if (!low.includes(JSON.stringify(String(c)).slice(1, -1).toLowerCase())) return `“${c}” ontbreekt in ${text.slice(0, 300)}.`;
  if (e.equals !== undefined && JSON.stringify(e.equals) !== text) return `Verwacht ${JSON.stringify(e.equals).slice(0, 200)}, kreeg ${text.slice(0, 200)}.`;
  for (const [p, v] of Object.entries(e.path ?? {})) if (JSON.stringify(getPath(r.value, p) ?? null) !== JSON.stringify(v)) return `${p}: verwacht ${JSON.stringify(v)}, kreeg ${JSON.stringify(getPath(r.value, p))}.`; return null;
}
