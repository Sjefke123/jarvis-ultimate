import type { Core } from '../core.ts';
import { HttpError } from '../lib/http.ts';
import { describeTrigger, type Automation, type Trigger } from '../automation/engine.ts';
import { describeWhen, parseWhen } from '../automation/when.ts';

/** Translates between storage and the public API, so clients never depend on the database layout. */
export const taskOut = (t: any) => ({ id: t.id, title: t.title, kind: t.kind, agent: t.agent, status: t.status, progress: t.progress, step: t.steps.at(-1)?.text ?? '', log: t.steps.map((s: any) => ({ ts: s.t, text: s.text, state: s.state })), result: t.result, error: t.error, ref: t.ref, created_at: t.ts, ended_at: t.status === 'bezig' ? null : t.updated_at });
export const triggerIn = (t: any): Trigger => {
  switch (t?.type) {
    case 'cron': return { type: 'schedule', when: { type: 'cron', expr: String(t.cron ?? '').trim() } };
    case 'when': { const w = parseWhen(String(t.text ?? '')); if (!w) throw new HttpError(400, `Ik begrijp het tijdstip “${t.text ?? ''}” niet. Schrijf bijvoorbeeld: elke werkdag om 8 uur, elke 30 minuten, morgen om 9:00.`); return { type: 'schedule', when: w.when }; }
    case 'event': return { type: 'event', event: String(t.event ?? ''), ...(t.filter && Object.keys(t.filter).length ? { match: t.filter } : {}) };
    case 'folder': return { type: 'watch', path: String(t.path ?? ''), ...(t.pattern ? { pattern: t.pattern } : {}) };
    case 'phrase': return { type: 'phrase', phrase: String(t.phrases?.[0] ?? t.phrase ?? '') };
    case 'webhook': case 'manual': case 'startup': return { type: t.type }; default: throw new HttpError(400, 'Kies wanneer de automatisering start.');
  }
};
export const triggerOut = (t: Trigger): any => { switch (t.type) { case 'schedule': return t.when.type === 'cron' ? { type: 'cron', cron: t.when.expr, text: describeWhen(t.when) } : { type: 'when', text: describeWhen(t.when) }; case 'event': return { type: 'event', event: t.event, filter: t.match ?? {} }; case 'watch': return { type: 'folder', path: t.path, pattern: t.pattern ?? '' }; case 'phrase': return { type: 'phrase', phrases: [t.phrase] }; case 'webhook': return { type: 'webhook' }; default: return { type: t.type }; } };
export const automationOut = (a: Automation): any => ({ ...a, trigger: triggerOut(a.trigger), describe: describeTrigger(a.trigger), ...(a.trigger.type === 'webhook' ? { hook: `/hook/${a.id}.${a.trigger.token}` } : {}) });
export function automationIn(k: Core, b: any): any { const old = b.id ? k.automation.get(b.id) : null; let trigger: Trigger; if (old && b.trigger && JSON.stringify(triggerOut(old.trigger)) === JSON.stringify({ ...b.trigger })) trigger = old.trigger; else trigger = b.trigger ? triggerIn(b.trigger) : old!.trigger; return { ...(b.id ? { id: b.id } : {}), name: b.name ?? old?.name, enabled: b.enabled, trigger, conditions: b.conditions ?? old?.conditions, actions: b.actions ?? old?.actions, grants: b.grants, once: b.once }; }
export const memoryOut = (m: any): any => { const tags: string[] = Array.isArray(m.tags) ? m.tags : m.tags ? String(m.tags).split(',') : []; return { id: m.id, kind: m.kind, text: m.text, tags: tags.filter((t) => !/^(slot:|pin$)/.test(t)), importance: m.importance, pinned: tags.includes('pin'), status: m.deleted ? 'verwijderd' : m.stale ? 'verouderd' : 'actief', source: m.source, project_id: m.project_id, created_at: m.created_at, updated_at: m.updated_at, used_at: m.last_used, uses: m.uses, valid_until: m.valid_until, score: m.score }; };
export const tagsIn = (tags: unknown, pinned: unknown, keep: string[] = []): string[] => [...new Set([...keep.filter((t) => t.startsWith('slot:')), ...(Array.isArray(tags) ? tags.map(String).filter((t) => !/^(slot:|pin$)/.test(t)) : keep.filter((t) => !/^(slot:|pin$)/.test(t))), ...((pinned === undefined ? keep.includes('pin') : pinned) ? ['pin'] : [])])];
