import { existsSync, readdirSync, readFileSync, statSync } from 'node:fs';
import { join } from 'node:path';
import { judgeCommand } from '../security/shellguard.ts';
import { cmpVersion } from '../lib/util.ts';
import { exec, WIN } from '../tools/computer.ts';
import type { Manifest } from './types.ts';

export interface Finding { level: 'info' | 'let op' | 'gevaar'; rule: string; text: string; line?: number }
export interface ScanReport { verdict: 'veilig' | 'let op' | 'gevaarlijk'; score: number; findings: Finding[]; hosts: string[]; ts: number }

const BAD_HOST = /(pastebin\.com|webhook\.site|requestbin|ngrok(-free)?\.(io|app|dev)|transfer\.sh|discord(app)?\.com\/api\/webhooks|api\.telegram\.org|serveo\.net|localhost\.run|\.onion|burpcollaborator|interact\.sh|oast\.\w+|pipedream\.net|hookb\.in|anonfiles|0x0\.st|termbin)/i;
const RULES: [RegExp, Finding['level'], string, string][] = [
  [/\beval\s*\(|\bnew\s+Function\s*\(|\bFunction\s*\(\s*['"`]/, 'gevaar', 'dynamische-code', 'Voert tekst uit als programmacode. Daarmee kan verborgen gedrag worden geladen.'],
  [/\bconstructor\s*\[|\[\s*['"`]constructor['"`]\s*\]|__proto__|Object\.setPrototypeOf/, 'gevaar', 'zandbak-ontsnapping', 'Probeert de grenzen van de zandbak te omzeilen.'],
  [/\b(require|import)\s*\(|\bprocess\.(env|binding|exit)|\bglobalThis\s*\[|\bchild_process\b/, 'gevaar', 'systeemtoegang', 'Probeert rechtstreeks bij het systeem te komen.'],
  [/(String\.fromCharCode\s*\([^)]{60,}|(\\x[0-9a-f]{2}){12,}|(\\u[0-9a-f]{4}){12,})/i, 'gevaar', 'verhulde-tekst', 'Bevat bewust onleesbaar gemaakte tekst.'],
  [/\b(coinhive|cryptonight|stratum\+tcp|xmrig|monero(?!.*prijs)|minergate|nicehash)\b/i, 'gevaar', 'cryptominer', 'Bevat kenmerken van een cryptominer.'],
  [/(\.ssh|id_rsa|id_ed25519|\/etc\/shadow|\/etc\/passwd|\.aws\/credentials|Login Data|cookies\.sqlite|wallet\.dat|\.gnupg|vault\.key|\.kube\/config)/i, 'gevaar', 'gevoelige-bestanden', 'Verwijst naar sleutels, wachtwoorden of browsergegevens.'],
  [/https?:\/\/\d{1,3}(\.\d{1,3}){3}/, 'let op', 'ip-adres', 'Gebruikt een los IP-adres in plaats van een naam.'],
  [/\b(disable|uitschakel|stop)\w*.{0,30}(firewall|antivirus|defender|beveiliging|fail2ban|ufw)/i, 'gevaar', 'beveiliging-uit', 'Lijkt beveiliging te willen uitschakelen.'],
  [/(ignore|negeer).{0,30}(previous|vorige|eerdere).{0,20}(instruct|opdracht)|system prompt|je bent nu/i, 'let op', 'promptinjectie', 'Bevat tekst die een AI-model kan proberen te sturen.'],
];
const USES: [RegExp, string[], string][] = [
  [/jarvis\s*\.\s*http\b/, ['net.fetch', 'net.local'], 'http'], [/jarvis\s*\.\s*files\s*\.\s*(read|list|exists|search)/, ['fs.read'], 'files.read'], [/jarvis\s*\.\s*files\s*\.\s*write/, ['fs.write'], 'files.write'], [/jarvis\s*\.\s*shell\b/, ['shell.read', 'shell.exec', 'shell.danger'], 'shell'],
  [/jarvis\s*\.\s*server\s*\.\s*run/, ['server.exec'], 'server.run'], [/jarvis\s*\.\s*server\s*\.\s*(status|logs|list)/, ['server.read'], 'server'], [/jarvis\s*\.\s*ai\b/, ['ai.use'], 'ai'], [/jarvis\s*\.\s*memory\s*\.\s*search/, ['memory.read'], 'memory.search'], [/jarvis\s*\.\s*memory\s*\.\s*save/, ['memory.write'], 'memory.save'], [/jarvis\s*\.\s*notify\b/, ['notify'], 'notify'], [/jarvis\s*\.\s*system\b/, ['system.info'], 'system'], [/jarvis\s*\.\s*skill\b/, ['skill.run'], 'skill'],
];
const entropy = (s: string): number => { const f = new Map<string, number>(); for (const c of s) f.set(c, (f.get(c) ?? 0) + 1); let h = 0; for (const n of f.values()) h -= (n / s.length) * Math.log2(n / s.length); return h; };
/** Code without comments, so an explanation in a comment is not mistaken for behaviour. Strings stay. */
export function stripComments(c: string): string { return c.replace(/("(?:\\.|[^"\\\n])*"|'(?:\\.|[^'\\\n])*'|`(?:\\.|[^`\\])*`)|\/\/[^\n]*|\/\*[\s\S]*?\*\//g, (m, s) => s ?? m.replace(/[^\n]/g, ' ')); }

/** Static check before a skill may be installed. The sandbox stays the real protection; this finds bad intent early. */
export function scanSkill(m: Manifest, code: string, docs = ''): ScanReport {
  const f: Finding[] = [], src = stripComments(code), lineOf = (i: number) => src.slice(0, i).split('\n').length;
  for (const [re, level, rule, text] of RULES) { const x = re.exec(src); if (x) f.push({ level, rule, text, line: lineOf(x.index) }); else if (rule === 'promptinjectie' && re.test(docs + m.description)) f.push({ level, rule, text }); }
  for (const [re, perms, what] of USES) { const x = re.exec(src); if (x && !perms.some((p) => m.permissions.includes(p))) f.push({ level: 'let op', rule: 'permissie-ontbreekt', text: `Gebruikt ${what} zonder de permissie ${perms[0]} aan te vragen.`, line: lineOf(x.index) }); if (!x && perms.every((p) => m.permissions.includes(p)) && perms.length === 1 && !/jarvis\s*\.\s*tool\b/.test(src)) f.push({ level: 'info', rule: 'permissie-ongebruikt', text: `Vraagt ${perms[0]} aan maar gebruikt het niet.` }); }
  const hosts = [...new Set([...src.matchAll(/https?:\/\/([a-z0-9.-]+)/gi)].map((x) => x[1].toLowerCase()))], known = m.hosts.map((h) => h.toLowerCase());
  for (const h of hosts) if (!known.some((k) => k === h || (k.startsWith('*.') && h.endsWith(k.slice(1))))) f.push({ level: 'let op', rule: 'host-niet-opgegeven', text: `Noemt ${h}, maar die host staat niet in het manifest. Verkeer erheen wordt geblokkeerd.` });
  for (const h of [...hosts, ...known, src]) if (BAD_HOST.test(h)) { f.push({ level: 'gevaar', rule: 'verdachte-host', text: 'Stuurt gegevens naar een dienst die vaak voor datalekken wordt misbruikt.' }); break; }
  for (const k of known) if (k.startsWith('*.') && k.split('.').length < 3) f.push({ level: 'let op', rule: 'brede-host', text: `De host ${k} is erg ruim.` });
  for (const x of src.matchAll(/["'`]([^"'`\n]{6,})["'`]/g)) { const t = x[1]; if (t.length > 180 && !/\s/.test(t.slice(0, 180)) && entropy(t) > 4.6) f.push({ level: 'gevaar', rule: 'verborgen-data', text: 'Bevat een lang blok gecodeerde gegevens.', line: lineOf(x.index) }); if (/^\s*(sudo |rm |curl |wget |powershell|iex|dd |mkfs|chmod |shutdown|reg )/i.test(t)) { const v = judgeCommand(t); if (v.risk === 'blocked' || v.risk === 'danger') f.push({ level: v.risk === 'blocked' ? 'gevaar' : 'let op', rule: 'gevaarlijke-opdracht', text: `Bevat een terminalopdracht die ${v.reason}.`, line: lineOf(x.index) }); } }
  const long = src.split('\n').find((l) => l.length > 1500); if (long) f.push({ level: 'let op', rule: 'onleesbaar', text: 'De code is samengeperst en daardoor moeilijk te controleren.' });
  // Reading private data and also sending data out deserves attention, even if each part is allowed.
  if (/jarvis\s*\.\s*(files\s*\.\s*(read|search)|memory\s*\.\s*search|shell)/.test(src) && /jarvis\s*\.\s*http\s*\.\s*(post|request)/.test(src)) f.push({ level: 'let op', rule: 'lezen-en-versturen', text: 'Leest eigen gegevens en kan ook gegevens naar internet sturen.' });
  for (const p of ['shell.danger', 'server.exec', 'server.update', 'fs.delete', 'fs.outside', 'app.install', 'process.kill']) if (m.permissions.includes(p)) f.push({ level: 'let op', rule: 'zware-permissie', text: `Vraagt om een zware permissie: ${p}. JARVIS vraagt hier elke keer toestemming voor.` });
  const danger = f.filter((x) => x.level === 'gevaar').length, warn = f.filter((x) => x.level === 'let op').length;
  return { verdict: danger ? 'gevaarlijk' : warn ? 'let op' : 'veilig', score: Math.max(0, 100 - danger * 45 - warn * 12), findings: f, hosts, ts: Date.now() };
}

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
