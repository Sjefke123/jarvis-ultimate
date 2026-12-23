import { existsSync, readdirSync, readFileSync } from 'node:fs';
import { join } from 'node:path';
import type { Db } from '../lib/db.ts';
import type { Bus } from '../lib/bus.ts';
import type { Log } from '../lib/log.ts';
import type { Audit } from '../security/audit.ts';
import type { Permissions } from '../security/permissions.ts';
import type { Vault } from '../security/vault.ts';
import type { SettingsStore } from '../config.ts';
import type { AiRouter } from '../ai/router.ts';
import type { MemoryEngine } from '../memory/memory.ts';
import type { Files } from '../tools/files.ts';
import type { Servers } from '../server/servers.ts';
import { checkArgs, type Tool, type ToolCtx, type Tools } from '../tools/registry.ts';
import { HttpError } from '../lib/http.ts';
import { cmpVersion, errMsg, getPath, isObj, norm, parseJson, sha256, sleep, truncate } from '../lib/util.ts';
import { cosine, hashVec } from '../memory/vector.ts';
import { guardedFetch, hostIsPrivate, hostMatches } from '../security/netguard.ts';
import { judgeCommand } from '../security/shellguard.ts';
import { shellExec } from '../tools/computer.ts';
import { runSandboxed, type Broker, type SandboxResult } from './sandbox.ts';
import { scanSkill, type ScanReport } from './scanner.ts';
import { checkManifest, toolName, type Bundle, type Manifest, type SkillTest } from './types.ts';

export interface SkillDeps { db: Db; bus: Bus; log: Log; audit: Audit; perms: Permissions; vault: Vault; settings: SettingsStore; ai: AiRouter; memory: MemoryEngine; files: Files; servers: Servers; tools: Tools; notify(title: string, body: string, level?: 'info' | 'warn' | 'error', data?: any): void }
export interface TestReport { ok: boolean; passed: number; total: number; ts: number; results: { name: string; ok: boolean; error?: string; ms: number }[] }
interface Row { id: string; name: string; version: string; category: string; status: string; enabled: number; source: string; manifest: string; created_at: number; updated_at: number; calls: number; fails: number; total_ms: number; last_used: number | null; last_error: string | null; last_test: string | null; scan: string | null }

export class Skills {
  private d: SkillDeps; private bundles = new Map<string, Bundle>();
  constructor(d: SkillDeps) {
    this.d = d; d.tools.addSource(() => this.tools());
    for (const r of d.db.all<Row>('SELECT * FROM skills')) { const b = this.loadVersion(r.id, r.version); if (b) this.bundles.set(r.id, b); }
  }
  private loadVersion(sid: string, version: string): Bundle | null { return parseJson<Bundle | null>(this.d.db.get('SELECT bundle FROM skill_versions WHERE skill_id=? AND version=?', sid, version)?.bundle, null); }
  private row(sid: string): Row { const r = this.d.db.get<Row>('SELECT * FROM skills WHERE id=?', sid); if (!r) throw new HttpError(404, `Skill “${sid}” is niet geïnstalleerd.`); return r; }
  bundle(sid: string): Bundle { const b = this.bundles.get(sid); if (!b) throw new HttpError(404, `Skill “${sid}” is niet geïnstalleerd.`); return b; }
  has(sid: string): boolean { return this.bundles.has(sid); }

  list(): any[] {
    return this.d.db.all<Row>('SELECT * FROM skills ORDER BY name').map((r) => {
      const m = parseJson<Manifest>(r.manifest, {} as Manifest), missing = (m.secrets ?? []).filter((s) => !this.d.vault.has(`skill:${r.id}:${s.name}`)).map((s) => s.label);
      return { id: r.id, name: r.name, version: r.version, category: r.category, enabled: !!r.enabled, source: r.source, icon: m.icon, description: m.description, permissions: m.permissions, hosts: m.hosts, actions: Object.entries(m.actions ?? {}).map(([name, a]) => ({ name, description: a.description, params: a.params, required: a.required ?? [], triggers: a.triggers ?? [] })), stats: { calls: r.calls, fails: r.fails, avgMs: r.calls ? Math.round(r.total_ms / r.calls) : null, lastUsed: r.last_used, lastError: r.last_error }, test: parseJson<TestReport | null>(r.last_test, null), scan: parseJson<ScanReport | null>(r.scan, null), missingSecrets: missing, health: this.health(r, missing), updatedAt: r.updated_at };
    });
  }
  private health(r: Row, missing: string[]): { ok: boolean; text: string } {
    const t = parseJson<TestReport | null>(r.last_test, null);
    if (missing.length) return { ok: false, text: `Vul nog in: ${missing.join(', ')}.` }; if (t && !t.ok) return { ok: false, text: `${t.total - t.passed} van ${t.total} tests mislukken.` };
    if (r.calls >= 5 && r.fails / r.calls > 0.6) return { ok: false, text: `Mislukte ${r.fails} van de ${r.calls} keer. Laat JARVIS deze skill verbeteren.` }; return { ok: true, text: 'Werkt' };
  }
  detail(sid: string): any { const b = this.bundle(sid), s = this.list().find((x) => x.id === sid); return { ...s, docs: b.docs, code: b.code, tests: b.tests, manifest: b.manifest, versions: this.versions(sid), settings: (b.manifest.settings ?? []).map((x) => ({ ...x, value: this.setting(sid, x.name) ?? x.default })), secrets: (b.manifest.secrets ?? []).map((x) => ({ ...x, set: this.d.vault.has(`skill:${sid}:${x.name}`) })) }; }
  versions(sid: string): { version: string; created_at: number; note: string }[] { return this.d.db.all('SELECT version, created_at, note FROM skill_versions WHERE skill_id=?', sid).sort((a: any, b: any) => cmpVersion(b.version, a.version)); }

  /** Everything a user should know before saying yes. */
  inspect(b: Bundle): { problems: string[]; scan: ScanReport; conflicts: string[]; replaces: string | null; hash: string } {
    const problems = checkManifest(b?.manifest); if (typeof b?.code !== 'string' || !/\bactions\s*\.\s*\w+\s*=/.test(b.code)) problems.push('De code definieert geen acties.'); if ((b?.code?.length ?? 0) > 300_000) problems.push('De code is te groot.');
    if (!problems.length) for (const a of Object.keys(b.manifest.actions)) if (!new RegExp(`\\bactions\\s*\\.\\s*${a}\\s*=`).test(b.code)) problems.push(`De actie ${a} staat wel in het manifest maar niet in de code.`);
    if (problems.length) return { problems, scan: { verdict: 'gevaarlijk', score: 0, findings: [], hosts: [], ts: Date.now() }, conflicts: [], replaces: null, hash: '' };
    return { problems, scan: scanSkill(b.manifest, b.code, b.docs ?? ''), conflicts: this.conflicts(b.manifest), replaces: this.has(b.manifest.id) ? this.row(b.manifest.id).version : null, hash: sha256(JSON.stringify(b)) };
  }
  conflicts(m: Manifest): string[] {
    const out: string[] = [], mine = Object.values(m.actions).flatMap((a) => a.triggers ?? []).map((t) => norm(t.replace(/\{\w+\}/g, 'x'))), v = hashVec(`${m.name} ${m.description}`);
    for (const [sid, b] of this.bundles) { if (sid === m.id) continue; for (const t of Object.values(b.manifest.actions).flatMap((a) => a.triggers ?? [])) if (mine.includes(norm(t.replace(/\{\w+\}/g, 'x')))) out.push(`De opdracht “${t}” wordt al gebruikt door ${b.manifest.name}.`); if (cosine(v, hashVec(`${b.manifest.name} ${b.manifest.description}`)) > 0.8) out.push(`Lijkt sterk op de bestaande skill ${b.manifest.name}.`); }
    return out;
  }

  /** Stores a checked bundle. Dangerous code is refused, whoever asks. Earlier versions stay available for rollback. */
  install(b: Bundle, o: { source: string; by: string; note?: string; enable?: boolean; test?: TestReport | null; grant?: boolean }): any {
    const r = this.inspect(b); if (r.problems.length) throw new HttpError(400, `Deze skill is niet geldig: ${r.problems.join('; ')}.`, 'skill_invalid');
    if (r.scan.verdict === 'gevaarlijk') { this.d.audit.add(o.by, 'skill.refused', b.manifest.id, 'geweigerd', r.scan.findings); throw new HttpError(403, `Niet geïnstalleerd: ${r.scan.findings.filter((f) => f.level === 'gevaar').map((f) => f.text).join(' ')}`, 'skill_danger'); }
    const m = b.manifest, had = this.d.db.get<Row>('SELECT * FROM skills WHERE id=?', m.id), t = Date.now(), clean: Bundle = { manifest: m, code: b.code, docs: String(b.docs ?? ''), tests: Array.isArray(b.tests) ? b.tests : [] };
    if (had && had.version === m.version && had.source !== 'ingebouwd') { const old = this.loadVersion(m.id, m.version); if (old && JSON.stringify(old) !== JSON.stringify(clean)) throw new HttpError(409, `Versie ${m.version} van ${m.name} bestaat al met andere inhoud. Verhoog het versienummer.`); }
    // New permissions in an update must be approved again.
    const extra = had ? m.permissions.filter((p) => !parseJson<Manifest>(had.manifest, m).permissions.includes(p)) : m.permissions;
    this.d.db.tx(() => {
      this.d.db.run('INSERT OR REPLACE INTO skill_versions(skill_id,version,bundle,created_at,note) VALUES(?,?,?,?,?)', m.id, m.version, JSON.stringify(clean), t, o.note ?? '');
      this.d.db.run('INSERT INTO skills(id,name,version,category,status,enabled,source,manifest,created_at,updated_at,scan,last_test) VALUES(?,?,?,?,?,?,?,?,?,?,?,?) ON CONFLICT(id) DO UPDATE SET name=excluded.name,version=excluded.version,category=excluded.category,status=excluded.status,source=excluded.source,manifest=excluded.manifest,updated_at=excluded.updated_at,scan=excluded.scan,last_test=excluded.last_test,last_error=NULL,calls=0,fails=0,total_ms=0', m.id, m.name, m.version, m.category, 'geïnstalleerd', (o.enable ?? true) ? 1 : 0, o.source, JSON.stringify(m), t, t, JSON.stringify(r.scan), o.test ? JSON.stringify(o.test) : null);
      for (const v of this.versions(m.id).slice(15)) this.d.db.run('DELETE FROM skill_versions WHERE skill_id=? AND version=?', m.id, v.version);
    });
    if (o.grant) for (const p of extra) if (this.d.perms.def(p).max === 'allow' && this.d.perms.effect(p, `skill:${m.id}`) === 'ask') this.d.perms.setPolicy(`skill:${m.id}`, p, 'allow');
    this.bundles.set(m.id, clean); this.d.audit.add(o.by, 'skill.install', `${m.id} ${m.version}`, 'ok', { source: o.source, permissions: m.permissions }); this.d.bus.emit('skills.changed', { id: m.id, action: had ? 'bijgewerkt' : 'geïnstalleerd', name: m.name });
    return this.list().find((s) => s.id === m.id);
  }
  setEnabled(sid: string, on: boolean, by = 'user'): void { this.row(sid); this.d.db.run('UPDATE skills SET enabled=? WHERE id=?', on ? 1 : 0, sid); this.d.audit.add(by, on ? 'skill.enable' : 'skill.disable', sid); this.d.bus.emit('skills.changed', { id: sid, action: on ? 'aan' : 'uit' }); }
  remove(sid: string, by = 'user'): void {
    const b = this.bundle(sid), users = [...this.bundles.values()].filter((x) => x.manifest.uses?.includes(sid)).map((x) => x.manifest.name); if (users.length) throw new HttpError(409, `${b.manifest.name} wordt nog gebruikt door ${users.join(', ')}.`);
    this.d.db.tx(() => { this.d.db.run('DELETE FROM skills WHERE id=?', sid); this.d.db.run('DELETE FROM skill_versions WHERE skill_id=?', sid); this.d.db.run('DELETE FROM skill_kv WHERE skill_id=?', sid); this.d.db.run('DELETE FROM policies WHERE scope=?', `skill:${sid}`); });
    for (const s of b.manifest.secrets ?? []) this.d.vault.delete(`skill:${sid}:${s.name}`); this.bundles.delete(sid);
    const gone = this.d.settings.state<string[]>('removedBuiltins', []); if (!gone.includes(sid)) this.d.settings.setState('removedBuiltins', [...gone, sid]);
    this.d.audit.add(by, 'skill.remove', sid); this.d.bus.emit('skills.changed', { id: sid, action: 'verwijderd' });
  }
  rollback(sid: string, version?: string, by = 'user'): any {
    const cur = this.row(sid), v = version ?? this.versions(sid).find((x) => cmpVersion(x.version, cur.version) < 0)?.version, b = v ? this.loadVersion(sid, v) : null; if (!b || !v) throw new HttpError(404, 'Er is geen eerdere versie om naar terug te gaan.');
    this.d.db.run('UPDATE skills SET version=?, manifest=?, name=?, category=?, scan=?, last_test=NULL, last_error=NULL, calls=0, fails=0, total_ms=0, updated_at=? WHERE id=?', v, JSON.stringify(b.manifest), b.manifest.name, b.manifest.category, JSON.stringify(scanSkill(b.manifest, b.code, b.docs)), Date.now(), sid);
    this.bundles.set(sid, b); this.d.audit.add(by, 'skill.rollback', `${sid} ${cur.version} → ${v}`); this.d.bus.emit('skills.changed', { id: sid, action: 'teruggezet' }); return this.list().find((s) => s.id === sid);
  }
  export(sid: string): Bundle & { format: string; sha256: string } { const b = this.bundle(sid); return { format: 'jarvis-skill/1', sha256: sha256(JSON.stringify(b)), ...b }; }
  parseImport(raw: any): Bundle { if (!isObj(raw) || !isObj(raw.manifest) || typeof raw.code !== 'string') throw new HttpError(400, 'Dit is geen JARVIS-skill.'); const b: Bundle = { manifest: raw.manifest as Manifest, code: raw.code, docs: String(raw.docs ?? ''), tests: Array.isArray(raw.tests) ? raw.tests : [] }; if (raw.sha256 && raw.sha256 !== sha256(JSON.stringify(b))) throw new HttpError(400, 'Het controlegetal klopt niet; het bestand is gewijzigd of beschadigd.', 'skill_hash'); return b; }

  // ---- settings and secrets ----------------------------------------------------------------------------------------------
  setting(sid: string, name: string): any { const r = this.d.db.get('SELECT v FROM skill_kv WHERE skill_id=? AND k=?', sid, `_set:${name}`); return r ? parseJson(r.v, undefined) : undefined; }
  configure(sid: string, p: { settings?: Record<string, unknown>; secrets?: Record<string, string | null> }): void {
    const m = this.bundle(sid).manifest;
    for (const [k, v] of Object.entries(p.settings ?? {})) { const s = m.settings?.find((x) => x.name === k); if (!s || typeof v !== s.type) throw new HttpError(400, `Instelling ${k} bestaat niet of heeft het verkeerde type.`); this.d.db.run('INSERT OR REPLACE INTO skill_kv(skill_id,k,v) VALUES(?,?,?)', sid, `_set:${k}`, JSON.stringify(v)); }
    for (const [k, v] of Object.entries(p.secrets ?? {})) { if (!m.secrets?.some((x) => x.name === k)) throw new HttpError(400, `Geheim ${k} bestaat niet.`); if (v) this.d.vault.set(`skill:${sid}:${k}`, v, `${m.name}: ${k}`); else this.d.vault.delete(`skill:${sid}:${k}`); }
    this.d.bus.emit('skills.changed', { id: sid, action: 'ingesteld' });
  }
  private ctx(m: Manifest, over: Record<string, unknown> = {}) { return { lang: this.d.settings.all.general.language, timezone: this.d.settings.all.general.timezone, settings: Object.fromEntries((m.settings ?? []).map((s) => [s.name, over[s.name] ?? this.setting(m.id, s.name) ?? s.default ?? null])) }; }

  // ---- running --------------------------------------------------------------------------------------------------------------
  async run(sid: string, action: string, raw: unknown, c: ToolCtx, depth = 0): Promise<SandboxResult> {
    const r = this.row(sid), b = this.bundle(sid); if (!r.enabled) throw new HttpError(409, `De skill ${r.name} staat uit.`);
    const a = b.manifest.actions[action]; if (!a) throw new HttpError(404, `${r.name} kent de actie “${action}” niet.`);
    const { args, problems } = checkArgs(a.params, a.required, raw); if (problems.length) throw new HttpError(400, `Ongeldige invoer: ${problems.join('; ')}.`);
    const res = await runSandboxed({ code: b.code, action, args, broker: this.broker(b.manifest, c, depth), ctx: this.ctx(b.manifest), signal: c.signal });
    this.d.db.run('UPDATE skills SET calls=calls+1, fails=fails+?, total_ms=total_ms+?, last_used=?, last_error=CASE WHEN ? IS NULL THEN last_error ELSE ? END WHERE id=?', res.ok ? 0 : 1, res.ms, Date.now(), res.error ?? null, res.error ?? null, sid);
    this.d.bus.emit('skill.done', { id: sid, action, ok: res.ok, error: res.error, ms: res.ms });
    return res;
  }

  /** Every call out of the sandbox lands here: first the manifest, then the user's policy, then the real work. */
  private broker(m: Manifest, c: ToolCtx, depth: number): Broker {
    const d = this.d, actor = { type: 'skill' as const, id: m.id }, only = new Set(m.permissions), sub: ToolCtx = { ...c, actor, only };
    const need = async (permission: string, title: string, detail = ''): Promise<void> => { if (!only.has(permission)) throw new Error(`De skill heeft de permissie ${permission} niet aangevraagd.`); await d.perms.require({ actor, permission, title: `${m.name}: ${title}`, detail, runId: c.runId, signal: c.signal }); };
    const store = (k: string): string => { if (!k || k.startsWith('_set:') || k.length > 200) throw new Error('Ongeldige sleutel.'); return k; };
    const place = async (p: string, write: boolean) => { const l = write ? d.files.writable(p) : d.files.locate(p); if (!l.inside) await need('fs.outside', `buiten de toegestane mappen: ${l.path}`); return l.path; };
    return async (name, a) => {
      switch (name) {
        case 'http': {
          const q = a[0], u = new URL(q.url), hidden = (s: string): string => s.replace(/\{\{secret:(\w+)\}\}/g, (_x, n) => { const def = m.secrets?.find((x) => x.name === n); if (!def) throw new Error(`Geheim ${n} is niet opgegeven in het manifest.`); if (!def.hosts.some((h) => hostMatches(u.hostname, h))) throw new Error(`Geheim ${n} mag niet naar ${u.hostname}.`); const v = d.vault.get(`skill:${m.id}:${n}`); if (!v) throw new Error(`Vul eerst “${def.label}” in bij de instellingen van deze skill.`); return v; });
          if (!m.hosts.some((h) => hostMatches(u.hostname, h))) throw new Error(`Geen netwerktoegang tot ${u.hostname}: die host staat niet in het manifest.`);
          const priv = await hostIsPrivate(u.hostname); await need(priv ? 'net.local' : 'net.fetch', `${q.method} ${u.hostname}${u.pathname}`);
          const r = await guardedFetch(hidden(q.url), { method: q.method, headers: Object.fromEntries(Object.entries<any>(q.headers ?? {}).map(([k, v]) => [k, hidden(String(v))])), body: q.body === undefined ? undefined : hidden(String(q.body)) }, { hosts: m.hosts, allowPrivate: priv, signal: c.signal, timeoutMs: Math.min(60_000, q.timeoutMs ?? 20_000), maxBytes: 3 << 20 });
          return { status: r.status, headers: r.headers, text: r.body.toString('utf8') };
        }
        case 'files.read': { const p = await place(a[0], false); await need('fs.read', `lezen: ${p}`); return d.files.read(p).text; }
        case 'files.exists': { const p = await place(a[0], false); await need('fs.read', `controleren: ${p}`); return existsSync(p); }
        case 'files.list': { const p = await place(a[0] ?? '.', false); await need('fs.read', `map bekijken: ${p}`); return d.files.list(p).items; }
        case 'files.search': { const p = await place(a[0]?.root ?? '~', false); await need('fs.read', `zoeken in ${p}`); return d.files.search({ ...a[0], root: p }).items; }
        case 'files.write': { const p = await place(a[0], true); await need('fs.write', `schrijven: ${p}`, truncate(String(a[1]), 1500)); return d.files.write(p, String(a[1]), `skill:${m.id}`); }
        case 'shell.run': { const v = judgeCommand(a[0]); if (v.risk === 'blocked') throw new Error(`Deze opdracht wordt nooit uitgevoerd: ${v.reason}.`); await need(v.risk === 'read' ? 'shell.read' : v.risk === 'danger' ? 'shell.danger' : 'shell.exec', `opdracht: ${a[0]}`, a[0]); const r = await shellExec(a[0], { timeoutMs: Math.min(120_000, a[1]?.timeoutMs ?? 45_000), signal: c.signal, cwd: d.files.workspace }); return { code: r.code, stdout: r.stdout, stderr: r.stderr }; }
        case 'server.list': await need('server.read', 'servers bekijken'); return d.servers.rows().map((s) => ({ id: s.id, name: s.name }));
        case 'server.status': await need('server.read', 'serverstatus lezen'); return d.servers.status(a[0]);
        case 'server.logs': await need('server.read', 'serverlogs lezen'); return d.servers.logs(a[0], a[1]);
        case 'server.run': { const v = judgeCommand(a[1]); if (v.risk === 'blocked') throw new Error(`Deze opdracht wordt nooit uitgevoerd: ${v.reason}.`); const s = d.servers.row(a[0]); if (v.risk === 'read' && only.has('server.read')) await need('server.read', `lezen op ${s.name}: ${a[1]}`); else await need('server.exec', `opdracht op ${s.name}: ${a[1]}`, a[1]); const r = await d.servers.exec(s, a[1], { signal: c.signal }); return { code: r.code, stdout: r.stdout, stderr: r.stderr }; }
        case 'system.status': { await need('system.info', 'systeemstatus lezen'); const { systemStatus } = await import('../tools/computer.ts'); return systemStatus('.'); }
        case 'ai.ask': { await need('ai.use', 'AI gebruiken'); const o = a[1] ?? {}; if (o.json) return d.ai.json(o.system ?? 'Voer de opdracht uit.', a[0], { agent: 'skill', signal: c.signal, maxTokens: 1500 }); return (await d.ai.chat({ messages: [...(o.system ? [{ role: 'system' as const, content: String(o.system) }] : []), { role: 'user', content: a[0] }], maxTokens: Math.min(3000, o.maxTokens ?? 800), signal: c.signal, noThink: true }, { agent: 'skill' })).text; }
        case 'memory.search': await need('memory.read', 'geheugen doorzoeken'); return (await d.memory.search(a[0], { limit: 8 })).map((x) => x.text);
        case 'memory.save': await need('memory.write', `onthouden: ${a[0]}`); return d.memory.add({ text: a[0], kind: 'skill', source: m.id }, `skill:${m.id}`).id;
        case 'store.get': return parseJson(d.db.get('SELECT v FROM skill_kv WHERE skill_id=? AND k=?', m.id, store(a[0]))?.v, null);
        case 'store.set': { const v = JSON.stringify(a[1] ?? null), size = Number(d.db.get("SELECT coalesce(sum(length(v)),0) n FROM skill_kv WHERE skill_id=? AND k<>?", m.id, a[0]).n); if (size + v.length > 1_000_000) throw new Error('De opslag van deze skill is vol (1 MB).'); d.db.run('INSERT OR REPLACE INTO skill_kv(skill_id,k,v) VALUES(?,?,?)', m.id, store(a[0]), v); return true; }
        case 'store.delete': d.db.run('DELETE FROM skill_kv WHERE skill_id=? AND k=?', m.id, store(a[0])); return true;
        case 'store.keys': return d.db.all("SELECT k FROM skill_kv WHERE skill_id=? AND k NOT LIKE '\\_set:%' ESCAPE '\\'", m.id).map((r) => r.k);
        case 'notify': await need('notify', a[0]); d.notify(a[0], a[1], 'info', { skill: m.id }); return true;
        case 'sleep': await sleep(a[0], c.signal); return true;
        case 'tool': { if (/^skill_/.test(a[0]) || a[0] === 'delegate') throw new Error('Gebruik jarvis.skill() voor andere skills.'); const r = await d.tools.call(a[0], a[1], sub); if (!r.ok) throw new Error(r.error ?? r.output); return r.data ?? null; }
        case 'skill': { if (depth >= 3) throw new Error('Skills roepen elkaar te diep aan.'); await need('skill.run', `skill ${a[0]} gebruiken`); const r = await this.run(a[0], a[1], a[2], c, depth + 1); if (!r.ok) throw new Error(`${a[0]}: ${r.error}`); return r.value; }
        default: throw new Error(`Onbekende functie: ${name}`);
      }
    };
  }

  // ---- testing ---------------------------------------------------------------------------------------------------------------
  /** Runs the tests of a bundle with pretend outside services: no network, no files, no real commands. */
  async test(b: Bundle, signal?: AbortSignal): Promise<TestReport> {
    const results: TestReport['results'] = [];
    for (const t of b.tests.slice(0, 40)) {
      const r = await runSandboxed({ code: b.code, action: t.action, args: checkArgs(b.manifest.actions[t.action]?.params ?? {}, [], t.args ?? {}).args, broker: mockBroker(b.manifest, t.mocks ?? {}), ctx: this.ctx(b.manifest, t.settings), signal, timeoutMs: 15_000 }), bad = judge(t, r);
      results.push({ name: t.name, ok: !bad, error: bad ?? undefined, ms: r.ms });
    }
    const passed = results.filter((x) => x.ok).length; return { ok: results.length > 0 && passed === results.length, passed, total: results.length, results, ts: Date.now() };
  }
  async testInstalled(sid: string): Promise<TestReport> { const t = await this.test(this.bundle(sid)); this.d.db.run('UPDATE skills SET last_test=? WHERE id=?', JSON.stringify(t), sid); this.d.bus.emit('skills.changed', { id: sid, action: 'getest' }); return t; }

  // ---- to the rest of JARVIS ----------------------------------------------------------------------------------------------------
  tools(): Tool[] {
    const out: Tool[] = [], on = new Set(this.d.db.all('SELECT id FROM skills WHERE enabled=1').map((r) => r.id));
    for (const [sid, b] of this.bundles) if (on.has(sid)) for (const [name, a] of Object.entries(b.manifest.actions)) out.push({ name: toolName(sid, name), group: 'skills', nl: `${b.manifest.name}: ${a.description}`, en: a.description, desc: `${a.description} (skill ${b.manifest.name})`, params: a.params, required: a.required, need: 'skill.run', readonly: a.readonly, say: () => `Skill ${b.manifest.name} gebruiken`, run: async (args, c) => { const r = await this.run(sid, name, args, c); if (!r.ok) throw new Error(r.error); return r.value; } });
    return out;
  }
  /** Finds a skill sentence such as "weer in {stad}" in what the user said. */
  matchTrigger(text: string): { skill: string; action: string; args: Record<string, string> } | null {
    const on = new Set(this.d.db.all('SELECT id FROM skills WHERE enabled=1').map((r) => r.id)), t = text.trim().replace(/[?!.]+$/, '');
    for (const [sid, b] of this.bundles) if (on.has(sid)) for (const [action, a] of Object.entries(b.manifest.actions)) for (const tr of a.triggers ?? []) {
      const keys: string[] = [], re = new RegExp('^' + tr.trim().split(/(\{\w+\})/).map((p) => { const k = /^\{(\w+)\}$/.exec(p); if (k) { keys.push(k[1]); return '(.{1,120}?)'; } return p.replace(/[.*+?^${}()|[\]\\]/g, '\\$&').replace(/\s+/g, '\\s+'); }).join('') + '$', 'i'), m = re.exec(t);
      if (!m) continue; const args = Object.fromEntries(keys.map((k, i) => [k, m[i + 1].trim()]));
      // A loose sentence such as "{aantal} {van} in {naar}" must not swallow ordinary conversation.
      if (keys.every((k) => (['number', 'integer'].includes(a.params?.[k]?.type) ? /^-?\d+([.,]\d+)?$/.test(args[k]) : args[k].length <= 80 && !/[?!;:\n]|[.,]\s/.test(args[k])))) return { skill: sid, action, args };
    }
    return null;
  }
  /** Skills that already do what is asked, so nothing is built twice. */
  similar(text: string, limit = 5): { id: string; name: string; score: number; description: string }[] { const v = hashVec(text); return [...this.bundles.values()].map((b) => ({ id: b.manifest.id, name: b.manifest.name, description: b.manifest.description, score: Math.round(100 * Math.max(cosine(v, hashVec(`${b.manifest.name} ${b.manifest.description}`)), ...Object.values(b.manifest.actions).map((a) => cosine(v, hashVec(`${b.manifest.name} ${a.description} ${(a.triggers ?? []).join(' ')}`))))) / 100 })).filter((x) => x.score > 0.2).sort((a, b) => b.score - a.score).slice(0, limit); }

  /** Installs or updates the skills that ship with JARVIS; a skill the user removed stays removed. */
  syncBuiltins(dir: string): void {
    if (!existsSync(dir)) return; const gone = this.d.settings.state<string[]>('removedBuiltins', []);
    for (const id of readdirSync(dir)) { const b = readSkillDir(join(dir, id)); if (!b || gone.includes(b.manifest.id)) continue; const cur = this.d.db.get<Row>('SELECT * FROM skills WHERE id=?', b.manifest.id); if (cur && (cur.source !== 'ingebouwd' || cmpVersion(b.manifest.version, cur.version) <= 0)) continue; try { this.install(b, { source: 'ingebouwd', by: 'system', enable: cur ? !!cur.enabled : true, note: 'Meegeleverd', grant: false }); } catch (e) { this.d.log.error(`Ingebouwde skill ${id} is ongeldig`, errMsg(e)); } }
  }
}

export function readSkillDir(dir: string): Bundle | null { const p = (f: string) => join(dir, f); if (!existsSync(p('skill.json')) || !existsSync(p('main.js'))) return null; return { manifest: JSON.parse(readFileSync(p('skill.json'), 'utf8')), code: readFileSync(p('main.js'), 'utf8'), docs: existsSync(p('SKILL.md')) ? readFileSync(p('SKILL.md'), 'utf8') : '', tests: existsSync(p('tests.json')) ? JSON.parse(readFileSync(p('tests.json'), 'utf8')) : [] }; }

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
