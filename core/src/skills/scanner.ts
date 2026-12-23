import { existsSync, readdirSync, readFileSync, statSync } from 'node:fs';
import { join } from 'node:path';
import { cmpVersion } from '../lib/util.ts';
import { exec, WIN } from '../tools/computer.ts';
export * from './scan.ts';

// ---- files and dependencies ---------------------------------------------------------------------------------------
/** Uses the virus scanner that is already on the computer. Says so honestly when there is none. */
export async function scanFile(path: string): Promise<{ scanner: string | null; clean: boolean | null; detail: string }> {
  if (WIN) {
    const base = join(process.env.ProgramData ?? 'C:\\ProgramData', 'Microsoft\\Windows Defender\\Platform'), exe = existsSync(base) ? readdirSync(base).sort(cmpVersion).reverse().map((v) => join(base, v, 'MpCmdRun.exe')).find(existsSync) : null;
    if (!exe) return { scanner: null, clean: null, detail: 'Windows Defender is niet gevonden.' };
    const r = await exec(exe, ['-Scan', '-ScanType', '3', '-File', path, '-DisableRemediation'], { timeoutMs: 180_000 }); return { scanner: 'Windows Defender', clean: r.code === 0, detail: r.code === 0 ? 'Geen bedreigingen gevonden.' : r.stdout.trim().slice(-400) };
  }
  for (const bin of ['clamdscan', 'clamscan']) { try { const r = await exec(bin, ['--no-summary', ...(bin === 'clamdscan' ? ['--fdpass'] : []), path], { timeoutMs: 180_000 }); if (r.code === 0 || r.code === 1) return { scanner: 'ClamAV', clean: r.code === 0, detail: r.code === 0 ? 'Geen bedreigingen gevonden.' : r.stdout.trim().slice(0, 400) }; } catch { /* not installed */ } }
  return { scanner: null, clean: null, detail: 'Er is geen virusscanner geïnstalleerd (bijvoorbeeld ClamAV).' };
}

export interface Dep { name: string; version: string; ecosystem: 'npm' | 'PyPI' | 'Maven' | 'crates.io' | 'Go' }
export function readDeps(dir: string): Dep[] {
  const out: Dep[] = [], read = (f: string): string | null => { const p = join(dir, f); return existsSync(p) && statSync(p).size < 20 << 20 ? readFileSync(p, 'utf8') : null; };
  const lock = read('package-lock.json'); if (lock) { try { for (const [k, v] of Object.entries<any>(JSON.parse(lock).packages ?? {})) if (k && v.version && !v.link) out.push({ name: k.replace(/^.*node_modules\//, ''), version: v.version, ecosystem: 'npm' }); } catch { /* damaged */ } }
  for (const l of (read('requirements.txt') ?? '').split('\n')) { const m = /^\s*([\w.-]+)(?:\[[^\]]*\])?\s*==\s*([\w.]+)/.exec(l); if (m) out.push({ name: m[1], version: m[2], ecosystem: 'PyPI' }); }
  for (const m of (read('pom.xml') ?? '').matchAll(/<dependency>\s*<groupId>([^<$]+)<\/groupId>\s*<artifactId>([^<$]+)<\/artifactId>\s*<version>([^<$]+)<\/version>/g)) out.push({ name: `${m[1]}:${m[2]}`, version: m[3], ecosystem: 'Maven' });
  for (const f of ['build.gradle', 'build.gradle.kts']) for (const m of (read(f) ?? '').matchAll(/["']([\w.-]+):([\w.-]+):(\d[\w.-]*)["']/g)) out.push({ name: `${m[1]}:${m[2]}`, version: m[3], ecosystem: 'Maven' });
  for (const m of (read('Cargo.lock') ?? '').matchAll(/name = "([^"]+)"\nversion = "([^"]+)"/g)) out.push({ name: m[1], version: m[2], ecosystem: 'crates.io' });
  for (const m of (read('go.sum') ?? '').matchAll(/^(\S+) v([\w.+-]+) h1:/gm)) out.push({ name: m[1], version: m[2], ecosystem: 'Go' });
  return out.filter((d, i) => out.findIndex((x) => x.name === d.name && x.version === d.version) === i).slice(0, 1000);
}
/** Known vulnerabilities from the public OSV database. Only package names and versions are sent. */
export async function scanDeps(deps: Dep[], endpoint = process.env.JARVIS_OSV_URL || 'https://api.osv.dev/v1/querybatch'): Promise<{ checked: number; vulnerable: { name: string; version: string; ids: string[] }[] }> {
  const vulnerable: { name: string; version: string; ids: string[] }[] = [];
  for (let i = 0; i < deps.length; i += 200) {
    const part = deps.slice(i, i + 200), r = await fetch(endpoint, { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify({ queries: part.map((d) => ({ package: { name: d.name, ecosystem: d.ecosystem }, version: d.version })) }), signal: AbortSignal.timeout(30_000) });
    if (!r.ok) throw new Error(`De kwetsbaarheidsdatabase gaf fout ${r.status}.`); const j: any = await r.json(); j.results.forEach((x: any, k: number) => { if (x.vulns?.length) vulnerable.push({ name: part[k].name, version: part[k].version, ids: x.vulns.map((v: any) => v.id) }); });
  }
  return { checked: deps.length, vulnerable };
}
