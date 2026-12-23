import type { Core } from '../core.ts';
import type { Actor } from '../security/permissions.ts';
import { HttpError } from '../lib/http.ts';
import { cmpVersion, errMsg, extractCode, isObj, truncate } from '../lib/util.ts';
import { CATEGORIES, checkManifest, SKILL_PERMISSIONS, type Bundle, type Manifest, type SkillAction, type SkillTest } from './types.ts';
import type { TaskHandle } from '../lib/tasks.ts';

const API = `De skill draait in een zandbak. Alleen dit bestaat (geen require, import, fetch, process of window):
actions.naam = async function (args, jarvis) { return { ..., tekst: "korte zin voor de gebruiker" }; };
jarvis.http.get(url, {headers}) / .post(url, json, {headers}) / .request(url, {method, headers, body}) -> {status, ok, text, json()}   permissie net.fetch (internet) of net.local (eigen netwerk); elke host moet in "hosts" staan
jarvis.files.read(pad) -> tekst | write(pad, tekst) | list(map) -> [{name,type,size,modified}] | exists(pad) | search({root,name,content,minMb,limit}) -> [{path,size}]   permissies fs.read / fs.write
jarvis.shell.run(opdracht) -> {code, stdout, stderr}   shell.read of shell.exec
jarvis.server.status(naam) | .logs(naam,{unit,errors,lines}) | .run(naam, opdracht)   server.read / server.exec
jarvis.system.status() system.info | jarvis.ai.ask(vraag,{system,json}) ai.use | jarvis.memory.search(q)/save(tekst) memory.read/memory.write | jarvis.notify(titel, tekst) notify
jarvis.store.get(sleutel, standaard)/set/delete/keys (eigen opslag, geen permissie nodig) | jarvis.settings.naam | jarvis.now() | jarvis.sleep(ms) | jarvis.skill(id, actie, args) skill.run
Geheimen: zet "{{secret:naam}}" in een header; de waarde is voor de code onzichtbaar.
Gooi bij problemen new Error("duidelijke Nederlandse uitleg").`;
const MANIFEST = `{"id":"korte-naam","name":"Leesbare naam","description":"wat de skill doet","category":"${CATEGORIES.join('|')}","version":"1.0.0","icon":"puzzle","permissions":[],"hosts":[],"secrets":[{"name":"sleutel","label":"API-sleutel","hosts":["api.x.nl"]}],"settings":[{"name":"x","label":"X","type":"string","default":""}],"actions":{"naam":{"description":"wat de actie doet","params":{"p":{"type":"string|number|integer|boolean|array|object","description":"uitleg"}},"required":["p"],"readonly":true,"triggers":["zin met {p}"]}}}`;
const TESTS = `[{"name":"wat wordt getest","action":"naam","args":{},"mocks":{"http":[{"match":"deel van de url","status":200,"json":{}}],"files":{"pad":"inhoud"},"shell":[{"match":"deel van opdracht","stdout":"","code":0}],"server":[{"match":"","stdout":""}],"serverStatus":{},"ai":"antwoord","store":{},"memory":[]},"expect":{"path":{"veld.0.naam":"waarde"},"contains":["tekst"],"error":"deel van de foutmelding"}}]`;

export interface FactoryReport { ok: boolean; status: 'geïnstalleerd' | 'wacht op goedkeuring' | 'bestaat al' | 'afgewezen'; id?: string; name?: string; text: string; task: string; tests?: any; scan?: any; draft?: string }

/** Builds a skill in twelve controlled steps. Nothing is installed without a passed test, a clean scan and the user's approval. */
export class Factory {
  private k: Core; private drafts = new Map<string, { bundle: Bundle; at: number; test: any; hash: string; note: string }>();
  constructor(k: Core) { this.k = k; }

  start(o: { request: string; improve?: string; combine?: string[]; force?: boolean }): { task: string } { const t = this.run({ ...o, actor: { type: 'agent', id: 'skills' } }); return { task: t.id }; }
  build(o: { request: string; improve?: string; combine?: string[]; force?: boolean; signal?: AbortSignal; runId?: string; actor?: Actor }): Promise<FactoryReport> { return this.run(o).done; }

  private run(o: { request: string; improve?: string; combine?: string[]; force?: boolean; signal?: AbortSignal; runId?: string; actor?: Actor }): { id: string; done: Promise<FactoryReport> } {
    const request = o.request?.trim(); if (!request || request.length < 8) throw new HttpError(400, 'Beschrijf wat de skill moet doen.'); if (o.improve) this.k.skills.bundle(o.improve);
    return this.k.tasks.start({ title: o.improve ? `Skill verbeteren: ${o.improve}` : `Skill maken: ${truncate(request, 90, false)}`, kind: 'skill', agent: 'skills', signal: o.signal }, (h) => this.make({ ...o, request }, h));
  }

  private async make(o: { request: string; improve?: string; combine?: string[]; force?: boolean; runId?: string; actor?: Actor }, h: TaskHandle): Promise<FactoryReport> {
    const { ai, skills } = this.k, old = o.improve ? skills.bundle(o.improve) : null, parts = (o.combine ?? []).map((x) => skills.bundle(x)), hint = { agent: 'skills', signal: h.signal }; let step = 0; const go = (t: string): void => { h.step(t); h.progress(step++ / 12); };
    go('1. Opdracht begrijpen');
    const plan = await ai.json<any>('Je ontwerpt een skill voor een persoonlijke assistent. Werk alleen uit wat gevraagd is.\nSchema: {"goal":"één zin","inputs":["wat de gebruiker opgeeft"],"output":"wat eruit komt","services":["openbare dienst of bestand of server dat nodig is"],"acceptance":["controleerbaar resultaat"],"possible":true,"why_not":""}', `Verzoek: ${o.request}${old ? `\nHet gaat om het verbeteren van de bestaande skill ${old.manifest.name}: ${old.manifest.description}` : ''}${parts.length ? `\nCombineer deze skills via jarvis.skill(): ${parts.map((p) => `${p.manifest.id} (${Object.keys(p.manifest.actions).join(', ')})`).join('; ')}` : ''}`, { ...hint, validate: (v) => (typeof v?.goal === 'string' ? null : '"goal" ontbreekt.') });
    if (plan.possible === false) return { ok: false, status: 'afgewezen', text: `Dit kan niet als skill: ${plan.why_not || 'onbekende reden'}`, task: h.id };
    go('2. Bestaande skills bekijken');
    const near = old || parts.length ? [] : skills.similar(`${o.request} ${plan.goal}`); if (near[0]?.score >= 0.72 && !o.force) return { ok: true, status: 'bestaat al', id: near[0].id, name: near[0].name, text: `De skill ${near[0].name} doet dit al: ${near[0].description}`, task: h.id };
    go('3. Bepalen wat er ontbreekt'); const lack = near.length ? `Lijkt deels op: ${near.map((n) => n.name).join(', ')}. Bouw alleen wat die niet kunnen.` : '';
    go('4. Ontwerp maken');
    const taken = new Set(skills.list().map((s) => s.id));
    const manifest = await ai.json<Manifest>(`Je schrijft het manifest van een skill. Vraag zo min mogelijk permissies. Toegestaan: ${SKILL_PERMISSIONS.join(', ')}.\n${API}\nSchema: ${MANIFEST}\nLaat secrets en settings weg als ze niet nodig zijn.`, `Doel: ${plan.goal}\nInvoer: ${(plan.inputs ?? []).join('; ')}\nUitkomst: ${plan.output}\nDiensten: ${(plan.services ?? []).join('; ')}\nEisen: ${(plan.acceptance ?? []).join('; ')}\n${lack}${old ? `\nHuidig manifest:\n${JSON.stringify(old.manifest)}\nGevraagde wijziging: ${o.request}\nHoud hetzelfde id.` : ''}`, { ...hint, maxTokens: 2500, validate: (m: any) => { if (isObj(m)) { m.version = old ? bump(old.manifest.version) : '1.0.0'; m.author = 'JARVIS Skill Factory'; if (old) m.id = old.manifest.id; m.hosts ??= []; m.permissions ??= []; if (parts.length) { m.uses = parts.map((p) => p.manifest.id); if (!m.permissions.includes('skill.run')) m.permissions.push('skill.run'); } } const e = checkManifest(m); if (!old && taken.has(m?.id)) e.push(`id "${m.id}" bestaat al, kies een andere naam`); return e.length ? e.join('; ') : null; } });
    go('5. Hulpmiddelen en permissies kiezen'); h.step(`5. Hulpmiddelen en permissies kiezen: ${manifest.permissions.length ? manifest.permissions.map((p) => this.k.perms.def(p).nl.toLowerCase()).join(', ') : 'geen permissies nodig'}`);
    go('6. Code en tests schrijven');
    const sys = `Je schrijft de code van een skill in modern JavaScript.\n${API}\nControleer invoer, behandel fouten en lege antwoorden. Schrijf complete code zonder plaatshouders.`;
    let code = '', tests: SkillTest[] = [], docs = '', why = '';
    const ask = async (extra: string): Promise<void> => { const r = await ai.chat({ messages: [{ role: 'system', content: `${sys}\nAntwoord met alleen één codeblok \`\`\`js.` }, { role: 'user', content: `Manifest:\n${JSON.stringify(manifest)}\nDoel: ${plan.goal}\nEisen: ${(plan.acceptance ?? []).join('; ')}${old && !code ? `\nHuidige code:\n${old.code}\nGevraagde wijziging: ${o.request}` : ''}${extra}` }], maxTokens: 6000, temperature: 0.2, signal: h.signal }, { ...hint, kind: 'code', minQuality: 60 }); const c = extractCode(r.text); if (!c || !/actions\s*\.\s*\w+\s*=/.test(c)) throw new Error('Het model gaf geen bruikbare code.'); code = c; };
    try { await ask(''); } catch { await ask('\nGeef alleen het codeblok met actions.naam = async function (args, jarvis) {...}'); }
    const writeTests = (extra = ''): Promise<SkillTest[]> => ai.json<any>(`Je schrijft tests voor een skill. Diensten worden nagebootst met "mocks"; er is geen echt internet. Test ook minstens één foutgeval. Verwacht alleen wat de code echt teruggeeft.\nSchema: {"tests":${TESTS}}`, `Manifest:\n${JSON.stringify(manifest)}\nCode:\n${code}\nEisen: ${(plan.acceptance ?? []).join('; ')}${extra}`, { ...hint, maxTokens: 3500, validate: (v) => { const t = v?.tests; if (!Array.isArray(t) || t.length < 2) return 'Minstens twee tests nodig.'; const bad = t.find((x) => !x?.name || !manifest.actions[x.action] || !isObj(x.expect) || !Object.keys(x.expect).length); return bad ? `Test "${bad?.name}" is onvolledig of gebruikt een onbekende actie.` : t.every((x) => x.expect.error !== undefined) ? 'Er moet ook een test zijn waarin het lukt.' : null; } }).then((v) => v.tests);
    tests = [...(old?.tests.filter((t) => manifest.actions[t.action]) ?? []), ...(await writeTests())].slice(0, 20);
    go('7. Testen in een geïsoleerde omgeving');
    let report = await skills.test({ manifest, code, docs, tests }, h.signal);
    for (let i = 1; !report.ok && i <= 4; i++) {
      const bad = report.results.filter((r) => !r.ok); h.step(`7. Fout gevonden, herstelronde ${i}: ${truncate(bad[0].error ?? '', 160, false)}`);
      const v = await ai.json<any>('Een skill faalt voor zijn tests. Zoek de echte oorzaak. Pas de code aan, of de test als die iets verwacht wat niet gevraagd is. Haal nooit een controle weg om te slagen.\nSchema: {"cause":"oorzaak","fix":"code|tests"}', `Manifest: ${JSON.stringify(manifest)}\nCode:\n${code}\nTests:\n${JSON.stringify(tests)}\nMislukt:\n${bad.map((b) => `- ${b.name}: ${b.error}`).join('\n')}`, { ...hint, validate: (x) => (['code', 'tests'].includes(x?.fix) ? null : '"fix" moet code of tests zijn.') }); why = String(v.cause ?? '');
      if (v.fix === 'code' || i >= 3) await ask(`\nVorige code:\n${code}\nMislukte tests:\n${bad.map((b) => `- ${b.name}: ${b.error}`).join('\n')}\nOorzaak: ${why}\nGeef de volledige verbeterde code.`); else tests = await writeTests(`\nEerdere tests hadden een verkeerde verwachting: ${bad.map((b) => `${b.name}: ${b.error}`).join('; ')}`);
      report = await skills.test({ manifest, code, docs, tests }, h.signal);
    }
    if (!report.ok) throw new Error(`De skill slaagt na 4 herstelrondes niet voor zijn tests en is daarom niet geïnstalleerd. Laatste fout: ${report.results.find((r) => !r.ok)?.error}`);
    go('8. Veiligheid controleren'); docs = `# ${manifest.name}\n\n${manifest.description}\n\n## Gebruik\n\n${(Object.entries(manifest.actions) as [string, SkillAction][]).map(([n, a]) => `- **${n}** — ${a.description}${a.triggers?.length ? ` Zeg bijvoorbeeld: ${a.triggers.map((t) => `“${t}”`).join(', ')}.` : ''}`).join('\n')}\n\n## Permissies\n\n${manifest.permissions.length ? manifest.permissions.map((p) => `- ${this.k.perms.def(p).nl}`).join('\n') : 'Geen.'}\n\nGemaakt door de Skill Factory op ${new Date().toLocaleDateString('nl-NL')} naar aanleiding van: “${o.request}”.`;
    const bundle: Bundle = { manifest, code, docs, tests }, check = skills.inspect(bundle); if (check.problems.length || check.scan.verdict === 'gevaarlijk') { this.k.audit.add('agent:skills', 'skill.refused', manifest.id, 'geweigerd', check.scan.findings); return { ok: false, status: 'afgewezen', name: manifest.name, text: `De skill is afgewezen bij de veiligheidscontrole: ${[...check.problems, ...check.scan.findings.filter((f) => f.level === 'gevaar').map((f) => f.text)].join(' ')}`, scan: check.scan, task: h.id }; }
    go('9. Toestemming vragen'); this.drafts.set(manifest.id, { bundle, at: Date.now(), test: report, hash: check.hash, note: old ? o.request : 'Gemaakt door de Skill Factory' }); for (const [d, x] of this.drafts) if (Date.now() - x.at > 7 * 86400_000) this.drafts.delete(d);
    try { await this.k.perms.require({ actor: o.actor?.type === 'user' ? { type: 'agent', id: 'skills' } : o.actor ?? { type: 'agent', id: 'skills' }, permission: 'skill.install', title: `${old ? 'Skill bijwerken' : 'Nieuwe skill installeren'}: ${manifest.name} ${manifest.version}`, detail: `${manifest.description}\n\nPermissies: ${manifest.permissions.map((p) => this.k.perms.def(p).nl).join(', ') || 'geen'}\nInternet: ${manifest.hosts.join(', ') || 'geen'}\nTests: ${report.passed} van ${report.total} geslaagd\nVeiligheid: ${check.scan.verdict}${check.scan.findings.length ? ` (${check.scan.findings.map((f) => f.text).join(' ')})` : ''}${check.conflicts.length ? `\nLet op: ${check.conflicts.join(' ')}` : ''}\n\n${code}`, runId: o.runId, signal: h.signal }); } catch (e) { return { ok: false, status: 'wacht op goedkeuring', id: manifest.id, name: manifest.name, text: `${manifest.name} is gebouwd en getest, maar niet geïnstalleerd (${errMsg(e)}). Je kunt hem bij Skill Factory alsnog goedkeuren.`, tests: report, scan: check.scan, draft: manifest.id, task: h.id }; }
    go('10. Installeren'); this.approve(manifest.id, check.hash); go('11. Documentatie opgeslagen'); go('12. Beschikbaar in de hele app');
    const trigger = (Object.values(manifest.actions) as SkillAction[])[0].triggers?.[0];
    return { ok: true, status: 'geïnstalleerd', id: manifest.id, name: manifest.name, text: `${manifest.name} ${manifest.version} is gebouwd, getest (${report.passed}/${report.total}) en geïnstalleerd.${trigger ? ` Probeer: “${trigger}”.` : ''}${manifest.secrets?.length ? ` Vul nog in bij de skill: ${manifest.secrets.map((s) => s.label).join(', ')}.` : ''}`, tests: report, scan: check.scan, task: h.id };
  }
  listDrafts(): any[] { return [...this.drafts.values()].map((d) => ({ id: d.bundle.manifest.id, manifest: d.bundle.manifest, code: d.bundle.code, docs: d.bundle.docs, test: d.test, hash: d.hash, at: d.at, check: this.k.skills.inspect(d.bundle) })); }
  approve(sid: string, hash: string): any { const d = this.drafts.get(sid); if (!d || d.hash !== hash) throw new HttpError(404, 'Dit concept bestaat niet meer of is veranderd.'); const s = this.k.skills.install(d.bundle, { source: 'factory', by: 'user', test: d.test, note: d.note, grant: true }); this.drafts.delete(sid); return s; }
  discard(sid: string): void { this.drafts.delete(sid); }

  /** Checks all installed skills: runs their tests, looks for conflicts and unused or failing skills. */
  async audit(): Promise<any> {
    const out = []; for (const s of this.k.skills.list()) { const t = await this.k.skills.testInstalled(s.id), c = this.k.skills.conflicts(this.k.skills.bundle(s.id).manifest), idle = s.stats.calls === 0 && Date.now() - s.updatedAt > 90 * 86400_000, bad = !t.ok || (s.stats.calls >= 5 && s.stats.fails / s.stats.calls > 0.6); out.push({ id: s.id, name: s.name, tests: `${t.passed}/${t.total}`, ok: !bad, conflicts: c, unused: idle }); if (bad) this.k.learning.suggest('skill', `Skill repareren: ${s.name}`, { skill: s.id, why: t.ok ? `Mislukt in ${s.stats.fails} van ${s.stats.calls} keer. Laatste fout: ${s.stats.lastError}` : t.results.find((r) => !r.ok)?.error }, `skillfix:${s.id}:${s.version}`); }
    return out;
  }
}
function bump(v: string): string { const [a, b, c] = v.split('.').map(Number), n = `${a}.${b}.${c + 1}`; return cmpVersion(n, v) > 0 ? n : `${a}.${b + 1}.0`; }
