import type { Core } from '../core.ts';
import { errMsg, withTimeout } from '../lib/util.ts';
import { AGENTS } from '../agents/defs.ts';

type Check = [id: string, name: string, run: (k: Core) => Promise<string> | string];
const need = (ok: unknown, bad: string): void => { if (!ok) throw new Error(bad); };
const n = (k: Core, sql: string, ...a: any[]): number => Number(k.db.get(sql, ...a)?.n ?? 0);
const ctx = (k: Core, signal: AbortSignal) => ({ actor: { type: 'system' as const, id: 'levels' }, runId: 'levels', signal, agent: 'main', depth: 0, emit: () => undefined, k });
/** Each check runs the real function or looks at what really happened on this installation. There is no way to unlock a level by hand. */
export const LEVELS: { n: number; name: string; nl: string; checks: Check[] }[] = [
  { n: 1, name: 'Basic', nl: 'Praten en eenvoudige opdrachten', checks: [
    ['ai', 'Een AI-model geeft antwoord', async (k) => { const r = await k.ai.chat({ messages: [{ role: 'user', content: 'Antwoord met alleen het woord: werkt' }], maxTokens: 30, noThink: true } as any, { kind: 'simple' }); need(r.text.trim(), 'Het model gaf een leeg antwoord.'); return `${r.providerName}: ${r.model}`; }],
    ['snel', 'Directe antwoorden zonder model', async (k) => { const t = k.tools.get('calculate') ?? k.tools.all().find((x) => /calc|reken/.test(x.name)); need(t, 'De rekentool ontbreekt.'); const r = await k.tools.call(t!.name, { [Object.keys(t!.params)[0]]: '12*12' }, ctx(k, AbortSignal.timeout(5000))); need(r.output.includes('144'), 'Verkeerde uitkomst.'); return '12 × 12 = 144'; }]] },
  { n: 2, name: 'Smart', nl: 'Onthouden en het juiste model kiezen', checks: [
    ['geheugen', 'Geheugen opslaan, terugvinden en wissen', async (k) => { const m = k.memory.add({ text: `Niveautest onderzeeboot ${Date.now()}`, kind: 'short', source: 'test' }, 'system'); try { const h = await k.memory.search('niveautest onderzeeboot'); need(h.some((x) => x.id === m.id), 'Niet teruggevonden.'); return 'Opgeslagen en teruggevonden'; } finally { k.memory.remove(m.id, 'system'); k.db.run('DELETE FROM memories WHERE id=?', m.id); } }],
    ['router', 'Elke bot krijgt een passend model', async (k) => { const p = Object.values(await k.ai.botPlan(AGENTS)); need(p.every(Boolean), `${p.filter((x) => !x).length} bots hebben nog geen model.`); return `${p.length} bots, ${new Set(p.map((x) => x!.model)).size} model(len)`; }]] },
  { n: 3, name: 'Advanced', nl: 'Tools en skills gebruiken', checks: [
    ['tools', 'Computertools werken', async (k) => { const r = await k.tools.call('system_status', {}, ctx(k, AbortSignal.timeout(15_000))); need(r.ok, r.error ?? 'mislukt'); return `${k.tools.all().length} tools beschikbaar`; }],
    ['skills', 'Skills slagen voor hun tests', async (k) => { const l = k.skills.list().filter((s) => s.enabled); need(l.length >= 3, 'Er zijn minder dan 3 skills actief.'); let ok = 0; for (const s of l.slice(0, 5)) if ((await k.skills.testInstalled(s.id)).ok) ok++; need(ok === Math.min(5, l.length), `${ok} van ${Math.min(5, l.length)} geslaagd`); return `${ok} skills getest`; }]] },
  { n: 4, name: 'Autonomous', nl: 'Zelf stappen zetten en automatiseren', checks: [
    ['stappen', 'Een opdracht met tools zelfstandig afgerond', (k) => { const c = n(k, "SELECT count(*) n FROM messages WHERE role='assistant' AND meta LIKE '%\"steps\":[{%' AND meta NOT LIKE '%\"error\":true%'"); need(c, 'Vraag JARVIS iets waarvoor hij een tool nodig heeft.'); return `${c} keer gelukt`; }],
    ['automatisering', 'Een automatisering heeft gewerkt', (k) => { const c = n(k, "SELECT count(*) n FROM automation_runs WHERE status='gelukt'"); need(c, 'Er is nog geen automatisering gelukt.'); return `${c} keer gelukt`; }]] },
  { n: 5, name: 'Skill Developer', nl: 'Zelf nieuwe skills maken', checks: [
    ['factory', 'De Skill Factory heeft een skill gemaakt die werkt', async (k) => { const s = k.skills.list().filter((x) => x.source === 'factory'); need(s.length, 'Laat JARVIS een skill maken in de Skill Factory.'); const t = await k.skills.testInstalled(s[0].id); need(t.ok, 'De tests van de gemaakte skill mislukken.'); return `${s[0].name}: ${t.passed}/${t.total} tests`; }]] },
  { n: 6, name: 'AI Engineer', nl: 'Modellen beheren en projecten bouwen', checks: [
    ['meting', 'Snelheid van een model is gemeten', (k) => { const c = n(k, 'SELECT count(*) n FROM benchmarks'); need(c, 'Meet bij Modellen de snelheid van een model.'); return `${c} metingen`; }],
    ['project', 'Een project is gebouwd en gecontroleerd', (k) => { const p = k.projects.list().find((x) => x.report?.verified); need(p, 'Laat JARVIS een project bouwen dat slaagt voor zijn tests.'); return p.name; }]] },
  { n: 7, name: 'System Intelligence', nl: 'Computer en servers bewaken', checks: [
    ['gezond', 'Zelfcontrole zonder fouten', async (k) => { const h = await k.maintenance.health(); need(h.ok, h.items.filter((i) => !i.ok).map((i) => i.name).join(', ')); return `${h.items.length} onderdelen gecontroleerd`; }],
    ['server', 'Een server wordt bewaakt', (k) => { const c = n(k, 'SELECT count(*) n FROM server_metrics WHERE ts>?', Date.now() - 86400_000); need(c, 'Koppel een server.'); return `${c} metingen vandaag`; }]] },
  { n: 8, name: 'Adaptive Intelligence', nl: 'Leren van resultaten', checks: [
    ['werkwijze', 'Een geleerde werkwijze', (k) => { const c = k.learning.workflows().length; need(c, 'Er is nog geen werkwijze geleerd.'); return `${c} werkwijzen`; }],
    ['zelfcontrole', 'Zelfevaluatie uitgevoerd', (k) => { const c = n(k, 'SELECT count(*) n FROM evaluations'); need(c, 'Er is nog geen complexe taak geëvalueerd.'); return `${c} evaluaties`; }],
    ['feedback', 'Feedback verwerkt', (k) => { const c = n(k, 'SELECT count(*) n FROM feedback'); need(c, 'Beoordeel een antwoord met duim omhoog of omlaag.'); return `${c} beoordelingen`; }]] },
  { n: 9, name: 'Autonomous Ecosystem', nl: 'Apparaten en diensten werken samen', checks: [
    ['apparaat', 'Een telefoon of andere computer is gekoppeld', (k) => { const d = k.devices.list(); need(d.length, 'Koppel je telefoon.'); return d.map((x) => x.name).join(', '); }],
    ['koppeling', 'Een koppeling werkt', (k) => { const p = k.plugins.rows().find((x) => x.enabled && x.last_ok && !x.last_error); need(p, 'Koppel bijvoorbeeld n8n, Home Assistant of GitHub.'); return p!.name; }]] },
  { n: 10, name: 'JARVIS Ultimate', nl: 'Alles werkt, ook met spraak en herstel', checks: [
    ['spraak', 'Spreken en verstaan', async (k) => { const a = await k.voice.speak('Goedemorgen, alles werkt.', { lang: 'nl' }); need(a.type === 'audio/wav', 'Installeer een offline stem om dit te controleren.'); const { unwav } = await import('../voice/voice.ts'); const t = await k.voice.transcribe(unwav(a.audio), 'nl'); need(/morgen|werkt/i.test(t.text), `Verstaan: “${t.text}”`); return `Verstaan: “${t.text}”`; }],
    ['backup', 'Een gecontroleerde back-up', (k) => { const b = k.maintenance.backups()[0]; need(b, 'Maak een back-up.'); return new Date(b.ts).toLocaleString('nl-NL'); }]] },
];

export class Levels {
  private k: Core; private busy: Promise<any> | null = null; constructor(k: Core) { this.k = k; }
  /** A level counts only when all checks of that level and every level below it passed. */
  view(): { level: number; levels: any[] } {
    const rows = new Map(this.k.db.all('SELECT * FROM level_checks').map((r) => [r.id, r])); let open = true, level = 0;
    const levels = LEVELS.map((l) => { const checks = l.checks.map(([cid, name]) => { const r = rows.get(`${l.n}.${cid}`); return { id: cid, name, ok: !!r?.ok, evidence: r?.evidence ?? 'Nog niet gecontroleerd', ts: r?.ts ?? null }; }); open = open && checks.every((c) => c.ok); if (open) level = l.n; return { n: l.n, name: l.name, nl: l.nl, unlocked: open, checks }; }); return { level, levels };
  }
  check(): Promise<any> { return (this.busy ??= this.run().finally(() => { this.busy = null; })); }
  private async run(): Promise<any> { const before = this.view().level; for (const l of LEVELS) await Promise.all(l.checks.map(async ([cid, name, fn]) => { let ok = 1, ev = ''; try { ev = await withTimeout(Promise.resolve(fn(this.k)), 90_000, name); } catch (e) { ok = 0; ev = errMsg(e); } this.k.db.run('INSERT OR REPLACE INTO level_checks(id,ok,evidence,ts) VALUES(?,?,?,?)', `${l.n}.${cid}`, ok, ev.slice(0, 500), Date.now()); })); const v = this.view(); if (v.level > before) this.k.notify(`Niveau ${v.level}: ${LEVELS[v.level - 1].name}`, LEVELS[v.level - 1].nl, 'info'); this.k.bus.emit('levels.changed', { level: v.level }); return v; }
}
