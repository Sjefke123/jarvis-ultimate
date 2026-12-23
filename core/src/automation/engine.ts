import { watch, type FSWatcher, existsSync, statSync } from 'node:fs';
import { randomBytes, timingSafeEqual } from 'node:crypto';
import { basename, join } from 'node:path';
import type { Core } from '../core.ts';
import { HttpError } from '../lib/http.ts';
import { errMsg, getPath, id, isObj, norm, parseJson, sleep, truncate } from '../lib/util.ts';
import { redact } from '../lib/log.ts';
import { describeWhen, nextCron, parseCron, type When } from './when.ts';

export type Trigger = { type: 'schedule'; when: When } | { type: 'event'; event: string; match?: Record<string, string> } | { type: 'watch'; path: string; pattern?: string; settleSec?: number } | { type: 'webhook'; token?: string } | { type: 'phrase'; phrase: string } | { type: 'startup' } | { type: 'manual' };
export interface Condition { left: string; op: '=' | '!=' | '>' | '<' | 'bevat' | 'bevat niet' | 'bestaat' | 'tussen'; right?: string }
export type Action = ({ type: 'tool'; tool: string; args?: any } | { type: 'prompt'; prompt: string; agent?: string } | { type: 'notify'; title: string; text?: string; ring?: boolean; level?: 'info' | 'warn' | 'error' } | { type: 'delay'; seconds: number } | { type: 'if'; if: Condition; then: Action[]; else?: Action[] } | { type: 'http'; url: string; method?: string; body?: any }) & { save?: string; continueOnError?: boolean };
export interface Automation { id: string; name: string; enabled: boolean; trigger: Trigger; conditions: Condition[]; actions: Action[]; grants: string[]; created_by: string; last_run: number | null; next_run: number | null; runs: number; fails: number; last_status: string | null; describe: string; once?: boolean }
export interface RunOutcome { id: string; status: 'gelukt' | 'mislukt' | 'overgeslagen'; output: string; steps: { name: string; ok: boolean; output: string }[] }
/** Events a workflow may react to. */
export const EVENTS: Record<string, string> = { 'server.alert': 'Er is een serverprobleem', 'server.recovered': 'Een serverprobleem is opgelost', 'server.offline': 'Een server is niet bereikbaar', 'task.update': 'Een taak verandert', 'skills.changed': 'Een skill verandert', 'learning.suggestion': 'JARVIS heeft een suggestie', 'device.online': 'Een apparaat maakt verbinding', 'device.offline': 'Een apparaat valt weg', 'error.repeated': 'Een fout komt steeds terug', 'ai.problem': 'Een AI-aanbieder heeft een probleem', 'maintenance.issue': 'Onderhoud vindt een probleem' };

export class Automations {
  private k: Core; private timer: NodeJS.Timeout | null = null; private watchers = new Map<string, FSWatcher>(); private off: (() => void)[] = []; private busy = new Set<string>(); private recent = new Map<string, number[]>(); private started = false; private abort = new AbortController();
  constructor(k: Core) { this.k = k; }
  private view = (r: any): Automation => { const trigger = parseJson<Trigger>(r.trigger, { type: 'manual' }), extra = parseJson<any>(r.conditions, {}); return { ...r, enabled: !!r.enabled, trigger, conditions: Array.isArray(extra) ? extra : extra.list ?? [], once: !!extra.once, actions: parseJson(r.actions, []), grants: parseJson(r.grants, []), describe: describeTrigger(trigger) }; };
  list(): Automation[] { return this.k.db.all('SELECT * FROM automations ORDER BY created_at DESC').map(this.view); }
  get(aid: string): Automation { const r = this.k.db.get('SELECT * FROM automations WHERE id=?', aid); if (!r) throw new HttpError(404, 'Automatisering niet gevonden.'); return this.view(r); }
  find(q: string): Automation { const n = norm(q), all = this.list(), x = all.find((a) => a.id === q || norm(a.name) === n) ?? all.find((a) => n.length > 2 && norm(a.name).includes(n)); if (!x) throw new HttpError(404, `Geen automatisering gevonden met de naam “${q}”.`); return x; }
  runs(aid: string, limit = 30): any[] { return this.k.db.all('SELECT * FROM automation_runs WHERE automation_id=? ORDER BY ts DESC LIMIT ?', aid, limit).map((r) => ({ ...r, output: parseJson(r.output, r.output) })); }

  save(i: { id?: string; name: string; enabled?: boolean; trigger: Trigger; conditions?: Condition[]; actions: Action[]; grants?: string[]; once?: boolean }, by = 'user'): Automation {
    if (!i.name?.trim()) throw new HttpError(400, 'Geef de automatisering een naam.'); this.validate(i.trigger, i.actions); const aid = i.id ?? id('aut'), old = i.id ? this.get(i.id) : null, t = Date.now();
    if (i.trigger.type === 'webhook') i.trigger.token ??= old?.trigger.type === 'webhook' ? old.trigger.token : randomBytes(18).toString('base64url');
    const grants = (by === 'user' ? i.grants ?? old?.grants ?? [] : old?.grants ?? []).filter((g) => this.k.perms.def(g).max === 'allow'), enabled = i.enabled ?? old?.enabled ?? true;
    this.k.db.run('INSERT INTO automations(id,name,enabled,trigger,conditions,actions,grants,created_by,created_at,updated_at,next_run) VALUES(?,?,?,?,?,?,?,?,?,?,?) ON CONFLICT(id) DO UPDATE SET name=excluded.name,enabled=excluded.enabled,trigger=excluded.trigger,conditions=excluded.conditions,actions=excluded.actions,grants=excluded.grants,updated_at=excluded.updated_at,next_run=excluded.next_run', aid, i.name.trim().slice(0, 100), enabled ? 1 : 0, JSON.stringify(i.trigger), JSON.stringify({ list: i.conditions ?? [], once: i.once ?? old?.once ?? false }), JSON.stringify(i.actions), JSON.stringify(grants), old?.created_by ?? by, t, t, enabled ? next(i.trigger, t) : null);
    this.k.audit.add(by, old ? 'automation.update' : 'automation.create', i.name); this.changed(aid); return this.get(aid);
  }
  private validate(t: Trigger, a: Action[], depth = 0): void {
    if (depth === 0) { if (!isObj(t)) throw new HttpError(400, 'Kies wanneer de automatisering start.'); if (t.type === 'schedule') { if (t.when?.type === 'cron') parseCron(t.when.expr); else if (t.when?.type === 'interval' ? !(t.when.minutes >= 1) : !(t.when?.type === 'at' && Number.isFinite(t.when.ts))) throw new HttpError(400, 'Ongeldig tijdstip.'); } if (t.type === 'event' && !t.event) throw new HttpError(400, 'Kies een gebeurtenis.'); if (t.type === 'watch' && !t.path) throw new HttpError(400, 'Kies een map.'); if (t.type === 'phrase' && (t.phrase?.length ?? 0) < 3) throw new HttpError(400, 'Kies een zin van minstens 3 tekens.'); }
    if (!Array.isArray(a) || (!a.length && depth === 0)) throw new HttpError(400, 'Voeg minstens één actie toe.'); if (depth > 4 || a.length > 40) throw new HttpError(400, 'Deze automatisering is te groot.');
    for (const x of a) { if (x.type === 'tool' && !this.k.tools.get(x.tool)) throw new HttpError(400, `Onbekende tool: ${x.tool}`); if (x.type === 'prompt' && !x.prompt) throw new HttpError(400, 'Vul een opdracht in.'); if (x.type === 'if') { this.validate(t, x.then, depth + 1); this.validate(t, x.else ?? [], depth + 1); } if (!['tool', 'prompt', 'notify', 'delay', 'if', 'http'].includes(x.type)) throw new HttpError(400, 'Onbekende actie.'); }
  }
  setEnabled(aid: string, on: boolean): void { const a = this.get(aid); this.k.db.run('UPDATE automations SET enabled=?, next_run=? WHERE id=?', on ? 1 : 0, on ? next(a.trigger, Date.now()) : null, aid); this.k.audit.add('user', on ? 'automation.on' : 'automation.off', a.name); this.changed(aid); }
  remove(aid: string): void { const a = this.get(aid); this.k.db.run('DELETE FROM automation_runs WHERE automation_id=?', aid); this.k.db.run('DELETE FROM automations WHERE id=?', aid); this.k.audit.add('user', 'automation.remove', a.name); this.changed(aid); }
  private changed(aid: string): void { this.k.bus.emit('automation.changed', { id: aid }); if (this.started) this.arm(); }

  // ---- triggers ------------------------------------------------------------------------------------------------------------
  start(): void {
    this.started = true; const t = Date.now();
    // A one-time reminder missed while JARVIS was off still counts; recurring ones simply continue.
    for (const a of this.list()) if (a.enabled && a.trigger.type === 'schedule' && a.trigger.when.type !== 'at' && (!a.next_run || a.next_run < t)) this.k.db.run('UPDATE automations SET next_run=? WHERE id=?', next(a.trigger, t), a.id);
    this.off.push(this.k.bus.on('*', (e) => { if (e.name === 'automation.changed' || e.name === 'automation.done') return; for (const a of this.eventList) if ((a.trigger as any).event === e.name && Object.entries((a.trigger as any).match ?? {}).every(([k, v]) => String(getPath(e.data, k) ?? '').toLowerCase().includes(String(v).toLowerCase()))) void this.fire(a.id, { ...e.data, gebeurtenis: e.name }); }));
    this.arm(); for (const a of this.list()) if (a.enabled && a.trigger.type === 'startup') void this.fire(a.id, { reden: 'opgestart' }); this.tick();
  }
  private eventList: Automation[] = [];
  private arm(): void {
    const all = this.list().filter((a) => a.enabled); this.eventList = all.filter((a) => a.trigger.type === 'event'); const want = new Set(all.filter((a) => a.trigger.type === 'watch').map((a) => a.id));
    for (const [aid, w] of this.watchers) { w.close(); this.watchers.delete(aid); }
    for (const a of all) if (a.trigger.type === 'watch' && want.has(a.id)) { try { this.watch(a, a.trigger); } catch (e) { this.k.log.warn(`Map volgen lukt niet voor ${a.name}`, errMsg(e)); } }
  }
  private watch(a: Automation, t: Extract<Trigger, { type: 'watch' }>): void {
    const dir = this.k.files.locate(t.path).path; if (!existsSync(dir)) return; const wait = new Map<string, NodeJS.Timeout>(), re = t.pattern ? new RegExp('^' + t.pattern.split('*').map((x) => x.replace(/[.+?^${}()|[\]\\]/g, '\\$&')).join('.*') + '$', 'i') : null;
    // Only report a file once it stops growing: a download is not finished at the first event.
    const check = (file: string, size = -1): void => { try { const s = statSync(file); if (!s.isFile()) return; if (s.size === size) { wait.delete(file); void this.fire(a.id, { bestand: file, naam: basename(file), grootte: s.size }); } else wait.set(file, setTimeout(() => check(file, s.size), (t.settleSec ?? 2) * 1000)); } catch { wait.delete(file); } };
    const seen = new Set<string>(); this.watchers.set(a.id, watch(dir, (_e, name) => { if (!name || /(\.part|\.crdownload|\.tmp|~)$/i.test(name) || (re && !re.test(name))) return; const f = join(dir, name); if (!existsSync(f)) { seen.delete(f); return; } if (seen.has(f)) return; seen.add(f); setTimeout(() => seen.delete(f), 15_000); if (!wait.has(f)) check(f); }));
  }
  /** Checks due work every few seconds; also survives a sleeping laptop. */
  private tick = (): void => { this.timer = setTimeout(this.tick, 5000); this.timer.unref?.(); this.due(); };
  due(t = Date.now()): void { if (!this.k.settings.all.automation.enabled) return; for (const r of this.k.db.all('SELECT * FROM automations WHERE enabled=1 AND next_run IS NOT NULL AND next_run<=?', t)) { const a = this.view(r); this.k.db.run('UPDATE automations SET next_run=? WHERE id=?', a.trigger.type === 'schedule' && a.trigger.when.type !== 'at' ? next(a.trigger, t) : null, a.id); void this.fire(a.id, { reden: 'schema' }); } }
  matchPhrase(t: string): Automation | null { const n = norm(t); return this.k.db.all("SELECT * FROM automations WHERE enabled=1 AND trigger LIKE '%\"phrase\"%'").map(this.view).find((a) => a.trigger.type === 'phrase' && norm(a.trigger.phrase) === n) ?? null; }
  webhook(aid: string, token: string, body: any): { ok: true } { const a = this.k.db.get('SELECT * FROM automations WHERE id=? AND enabled=1', aid), v = a ? this.view(a) : null, want = v?.trigger.type === 'webhook' ? v.trigger.token ?? '' : ''; if (!want || token.length !== want.length || !timingSafeEqual(Buffer.from(token), Buffer.from(want))) throw new HttpError(404, 'Onbekende webhook.'); void this.fire(aid, isObj(body) ? { ...body, body } : { body }); return { ok: true }; }

  // ---- running ----------------------------------------------------------------------------------------------------------------
  async fire(aid: string, data: any = {}): Promise<RunOutcome> {
    const a = this.get(aid), rid = id('arn'), t0 = Date.now(), steps: RunOutcome['steps'] = [], vars: any = { ...data, nu: new Date().toLocaleString('nl-NL'), datum: new Date().toISOString().slice(0, 10), naam_automatisering: a.name };
    const finish = (status: RunOutcome['status'], output: string): RunOutcome => { const o = { id: rid, status, output: truncate(redact(output), 6000), steps }; this.k.db.run('INSERT INTO automation_runs(id,automation_id,ts,ms,trigger,status,output) VALUES(?,?,?,?,?,?,?)', rid, aid, t0, Date.now() - t0, truncate(redact(JSON.stringify(data)), 2000, false), status, JSON.stringify(o)); if (status !== 'overgeslagen') this.k.db.run('UPDATE automations SET last_run=?, runs=runs+1, fails=fails+?, last_status=? WHERE id=?', t0, status === 'mislukt' ? 1 : 0, status, aid); this.k.bus.emit('automation.done', { id: aid, name: a.name, status, output: o.output }); return o; };
    if (this.busy.has(aid)) return finish('overgeslagen', 'De vorige keer is nog bezig.');
    // Two workflows that trigger each other may not run forever.
    const l = (this.recent.get(aid) ?? []).filter((x) => t0 - x < 60_000); if (l.length >= 20) { this.setEnabled(aid, false); this.k.notify(`Automatisering gestopt: ${a.name}`, 'Hij startte meer dan 20 keer in een minuut. Controleer of hij zichzelf niet steeds opnieuw start.', 'warn'); return finish('overgeslagen', 'Gestopt: te vaak achter elkaar.'); } l.push(t0); this.recent.set(aid, l);
    if (!a.conditions.every((c) => test(c, vars))) return finish('overgeslagen', 'Er werd niet aan de voorwaarden voldaan.');
    this.busy.add(aid); const runId = id('run'), actor = { type: 'automation' as const, id: aid }; this.k.perms.grantRun(runId, a.grants);
    let lastText = '';
    const spoken = (o: any, d: string): string => (typeof o?.tekst === 'string' ? o.tekst : typeof o?.samenvatting === 'string' ? o.samenvatting : d);
    const exec = async (list: Action[]): Promise<void> => {
      for (const x of list) {
        let name = x.type as string, out: any = null;
        try {
          if (x.type === 'tool') { name = this.k.tools.get(x.tool)?.nl ?? x.tool; const r = await this.k.tools.call(x.tool, fill(x.args ?? {}, vars), { actor, runId, signal: this.abort.signal, agent: 'automation', depth: 1, emit: () => undefined }); if (!r.ok) throw new Error(r.error ?? r.output); out = r.data ?? r.output; lastText = spoken(out, r.output); }
          else if (x.type === 'prompt') { name = 'Opdracht aan JARVIS'; const p = String(fill(x.prompt, vars)), ctx = { actor, runId, signal: this.abort.signal, agent: 'main', depth: 0, emit: () => undefined }, q = await this.k.quick(p, ctx); if (q) { if (!q.ok) throw new Error(q.text); lastText = q.text; } else { const r = await this.k.runner.run({ agent: x.agent ?? 'main', goal: p, actor, grants: a.grants, signal: this.abort.signal }); if (!r.ok) throw new Error(r.text); lastText = r.text; } out = lastText; }
          else if (x.type === 'notify') { name = 'Melding'; this.k.notify(textOf(fill(x.title, vars)), textOf(fill(x.text ?? '', { ...vars, laatste: lastText })), x.level ?? 'info', { automation: aid, ring: x.ring }); out = 'verstuurd'; }
          else if (x.type === 'delay') { name = 'Wachten'; await sleep(Math.min(86_400, Math.max(0, x.seconds)) * 1000, this.abort.signal); out = `${x.seconds} s`; }
          else if (x.type === 'http') { name = 'Webverzoek'; const r = await this.k.plugins.request(String(fill(x.url, vars)), { method: x.method ?? 'POST', json: fill(x.body ?? vars, vars), actor, runId }); if (r.status >= 400) throw new Error(`Fout ${r.status}`); out = r.data; lastText = typeof r.data === 'string' ? r.data : JSON.stringify(r.data); }
          else if (x.type === 'if') { const ok = test(x.if, { ...vars, laatste: lastText }); steps.push({ name: `Als ${x.if.left} ${x.if.op} ${x.if.right ?? ''}`, ok: true, output: ok ? 'ja' : 'nee' }); await exec(ok ? x.then : x.else ?? []); continue; }
          vars.laatste = lastText; if (x.save) vars[x.save] = out; steps.push({ name, ok: true, output: truncate(typeof out === 'string' ? out : JSON.stringify(out ?? ''), 1500) });
        } catch (e) { steps.push({ name, ok: false, output: errMsg(e) }); vars.fout = errMsg(e); if (!x.continueOnError) throw new Error(`${name}: ${errMsg(e)}`); }
      }
    };
    try { await exec(a.actions); const r = finish('gelukt', lastText); if (a.once) { this.k.db.run('UPDATE automations SET enabled=0, next_run=NULL WHERE id=?', aid); this.changed(aid); } return r; } catch (e) { this.k.learning.errorSeen(`automatisering ${a.name}`, errMsg(e)); if (a.trigger.type !== 'manual' && !(data as any)?.stil) this.k.notify(`Automatisering mislukt: ${a.name}`, errMsg(e), 'warn', { automation: aid }); return finish('mislukt', errMsg(e)); } finally { this.busy.delete(aid); this.k.perms.endRun(runId); }
  }
  /** Permissions this automation will need while nobody is watching. */
  async needs(a: { actions: Action[] }): Promise<{ permission: string; label: string; grantable: boolean }[]> { const out = new Set<string>(), walk = async (l: Action[]): Promise<void> => { for (const x of l) { if (x.type === 'tool') { const t = this.k.tools.get(x.tool); try { const n = !t?.need ? [] : typeof t.need === 'string' ? [{ permission: t.need }] : await t.need(x.args ?? {}, { actor: { type: 'automation', id: 'x' }, runId: '', signal: this.abort.signal, agent: '', depth: 0, emit: () => undefined }); for (const p of n) out.add(p.permission); } catch { /* depends on data at run time */ } } if (x.type === 'if') { await walk(x.then); await walk(x.else ?? []); } if (x.type === 'http') out.add('integration.write'); } }; await walk(a.actions); return [...out].map((p) => this.k.perms.def(p)).filter((d) => this.k.perms.effect(d.id, 'automation:*') !== 'allow').map((d) => ({ permission: d.id, label: d.nl, grantable: d.max === 'allow' })); }
  stop(): void { this.started = false; if (this.timer) clearTimeout(this.timer); this.abort.abort(); this.abort = new AbortController(); for (const w of this.watchers.values()) w.close(); this.watchers.clear(); for (const f of this.off.splice(0)) f(); }
}
function next(t: Trigger, from: number): number | null { if (t.type !== 'schedule') return null; return t.when.type === 'at' ? t.when.ts : t.when.type === 'interval' ? from + t.when.minutes * 60_000 : nextCron(t.when.expr, from); }
export function describeTrigger(t: Trigger): string { return t.type === 'schedule' ? describeWhen(t.when) : t.type === 'event' ? `als: ${(EVENTS[t.event] ?? t.event).toLowerCase()}` : t.type === 'watch' ? `nieuw bestand in ${t.path}${t.pattern ? ` (${t.pattern})` : ''}` : t.type === 'webhook' ? 'via een webhook' : t.type === 'phrase' ? `als je zegt “${t.phrase}”` : t.type === 'startup' ? 'bij het opstarten' : 'alleen handmatig'; }
/** How a value reads in a sentence: its own summary, its only value, or JSON. */
export const textOf = (x: any): string => (x === undefined || x === null ? '' : typeof x !== 'object' ? String(x) : typeof x.tekst === 'string' ? x.tekst : !Array.isArray(x) && Object.keys(x).length === 1 && typeof Object.values(x)[0] !== 'object' ? String(Object.values(x)[0]) : JSON.stringify(x));
/** Fills {{path}} from the variables. A value that is only a placeholder keeps its type. */
export function fill(v: any, vars: any): any {
  if (typeof v === 'string') { const only = /^\{\{\s*([\w.]+)\s*\}\}$/.exec(v); if (only) { const x: any = getPath(vars, only[1]); return x === undefined ? '' : typeof x === 'object' && x && typeof x.tekst === 'string' ? x.tekst : x; } return v.replace(/\{\{\s*([\w.]+)\s*\}\}/g, (_m, p) => { const x: any = getPath(vars, p); return textOf(x); }); }
  return Array.isArray(v) ? v.map((x) => fill(x, vars)) : isObj(v) ? Object.fromEntries(Object.entries(v).map(([k, x]) => [k, fill(x, vars)])) : v;
}
export function test(c: Condition, vars: any): boolean {
  const l = c.left.includes('{{') ? fill(c.left, vars) : getPath(vars, c.left), r = c.right === undefined ? '' : fill(c.right, vars), ls = String(l ?? '').toLowerCase(), rs = String(r).toLowerCase(), num = (x: any) => parseFloat(String(x).replace(',', '.'));
  switch (c.op) { case '=': return ls === rs || (ls !== '' && num(l) === num(r) && !isNaN(num(l)) && /^[\d.,-]+$/.test(ls)); case '!=': return ls !== rs; case '>': return num(l) > num(r); case '<': return num(l) < num(r); case 'bevat': return ls.includes(rs); case 'bevat niet': return !ls.includes(rs); case 'bestaat': return l !== undefined && l !== null && l !== ''; case 'tussen': { const [a, b] = String(r).split('-').map((x) => { const [h, m] = x.trim().split(':').map(Number); return h * 60 + (m || 0); }), n = new Date(), x = c.left === 'tijd' ? n.getHours() * 60 + n.getMinutes() : num(l); return a <= b ? x >= a && x < b : x >= a || x < b; } default: return false; }
}
/** Ready-made starting points; the user picks one and can change everything. */
export const RECIPES: { id: string; name: string; nl: string; trigger: Trigger; conditions?: Condition[]; actions: Action[]; needs?: string }[] = [
  { id: 'ochtendcheck', name: 'Ochtendcontrole server', nl: 'Elke ochtend een kort serverrapport als melding', trigger: { type: 'schedule', when: { type: 'cron', expr: '30 7 * * *' } }, actions: [{ type: 'tool', tool: 'skill_serverrapport__rapport', args: {}, save: 'rapport' }, { type: 'notify', title: 'Serverrapport', text: '{{rapport.tekst}}' }], needs: 'server' },
  { id: 'serveralarm', name: 'Serverprobleem uitzoeken', nl: 'Bij een serverprobleem leest JARVIS de foutlogs en stuurt een uitleg', trigger: { type: 'event', event: 'server.alert' }, actions: [{ type: 'tool', tool: 'server_logs', args: { errors: true, lines: 40 }, save: 'logs', continueOnError: true }, { type: 'prompt', prompt: 'Er is een serverprobleem: {{title}}. {{detail}}\nLogs:\n{{logs}}\nLeg in drie zinnen uit wat er waarschijnlijk mis is en wat ik kan doen. Voer niets uit.', agent: 'servers', save: 'uitleg' }, { type: 'notify', title: 'Uitleg: {{title}}', text: '{{uitleg}}', level: 'warn' }], needs: 'server' },
  { id: 'backup', name: 'Dagelijkse back-up van JARVIS', nl: 'Elke nacht een versleutelde back-up', trigger: { type: 'schedule', when: { type: 'cron', expr: '15 4 * * *' } }, actions: [{ type: 'tool', tool: 'jarvis_maintain', args: { action: 'back-up' } }] },
  { id: 'downloads', name: 'Downloads automatisch ordenen', nl: 'Nieuwe bestanden in Downloads gaan elke avond naar de juiste map', trigger: { type: 'schedule', when: { type: 'cron', expr: '0 21 * * *' } }, actions: [{ type: 'tool', tool: 'folder_organize', args: { path: 'Downloads', by: 'type', apply: true }, save: 'r' }, { type: 'if', if: { left: 'r.moved', op: '>', right: '0' }, then: [{ type: 'notify', title: 'Downloads geordend', text: '{{r.moved}} bestanden verplaatst.' }] }] },
  { id: 'projectmap', name: 'Projectmap volgen', nl: 'Meldt nieuwe bestanden in je JARVIS-map', trigger: { type: 'watch', path: '~/JARVIS' }, actions: [{ type: 'notify', title: 'Nieuw bestand', text: '{{naam}}' }] },
  { id: 'updates', name: 'Wekelijkse updatecontrole', nl: 'Kijkt elke maandag of je server updates heeft', trigger: { type: 'schedule', when: { type: 'cron', expr: '0 9 * * 1' } }, actions: [{ type: 'tool', tool: 'server_check', args: { what: 'updates' }, save: 'u' }, { type: 'if', if: { left: 'u.count', op: '>', right: '0' }, then: [{ type: 'notify', title: 'Serverupdates', text: '{{u.count}} updates, waarvan {{u.security}} voor beveiliging.' }] }], needs: 'server' },
  { id: 'dagrapport', name: 'Dagoverzicht', nl: 'Elke ochtend weer, nieuws en serverstatus', trigger: { type: 'schedule', when: { type: 'cron', expr: '0 8 * * *' } }, actions: [{ type: 'tool', tool: 'skill_dagoverzicht__overzicht', args: {}, save: 'o' }, { type: 'notify', title: 'Dagoverzicht', text: '{{o.tekst}}' }] },
  { id: 'fouten', name: 'Terugkerende fouten uitleggen', nl: 'Als een fout steeds terugkomt, zoekt JARVIS de oorzaak', trigger: { type: 'event', event: 'error.repeated' }, actions: [{ type: 'prompt', prompt: 'Deze fout komt steeds terug: {{sample}}. Leg de waarschijnlijke oorzaak uit en geef één concrete oplossing. Voer niets uit.', agent: 'debugging', save: 'u' }, { type: 'notify', title: 'Terugkerende fout', text: '{{u}}' }] },
  { id: 'n8n', name: 'n8n-workflow starten bij serverprobleem', nl: 'Stuurt het probleem naar een webhook van je bestaande n8n', trigger: { type: 'event', event: 'server.alert' }, actions: [{ type: 'http', url: 'https://jouw-n8n/webhook/jarvis', body: { titel: '{{title}}', detail: '{{detail}}' } }], needs: 'n8n' },
];
