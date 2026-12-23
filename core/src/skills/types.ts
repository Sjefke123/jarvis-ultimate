import type { Param } from '../tools/registry.ts';
import { PERMISSIONS } from '../security/permissions.ts';
import { isObj } from '../lib/util.ts';

export interface SkillAction { description: string; params: Record<string, Param>; required?: string[]; readonly?: boolean; /** Sentences that start this action without AI, e.g. "weer in {stad}". */ triggers?: string[] }
export interface SkillSecret { name: string; label: string; hosts: string[] }
export interface SkillSetting { name: string; label: string; type: 'string' | 'number' | 'boolean'; default?: string | number | boolean }
export interface Manifest { id: string; name: string; description: string; category: string; version: string; author?: string; icon?: string; permissions: string[]; hosts: string[]; secrets?: SkillSecret[]; settings?: SkillSetting[]; actions: Record<string, SkillAction>; tools?: string[]; uses?: string[] }
export interface SkillTest { name: string; action: string; args?: any; mocks?: any; settings?: Record<string, unknown>; expect: { error?: string; contains?: string[]; equals?: any; path?: Record<string, any>; type?: string } }
export interface Bundle { manifest: Manifest; code: string; docs: string; tests: SkillTest[] }
export const CATEGORIES = ['Dagelijks', 'Internet', 'Bestanden', 'Computer', 'Server', 'Ontwikkelen', 'Koppelingen', 'Slim huis', 'Geld', 'Overig'];

/** Only these can be granted to a skill at all. */
export const SKILL_PERMISSIONS = PERMISSIONS.filter((p) => !['settings.change', 'skill.install', 'system.settings', 'memory.delete'].includes(p.id)).map((p) => p.id);
const KNOWN = new Set(SKILL_PERMISSIONS);

/** Returns every problem at once, so a model or author can repair the manifest in one go. */
export function checkManifest(m: any): string[] {
  const e: string[] = []; if (!isObj(m)) return ['Het manifest ontbreekt.'];
  if (!/^[a-z][a-z0-9-]{1,39}$/.test(m.id ?? '')) e.push('id: 2-40 kleine letters, cijfers of streepjes, beginnend met een letter');
  if (typeof m.name !== 'string' || m.name.length < 2 || m.name.length > 60) e.push('name: 2-60 tekens');
  if (typeof m.description !== 'string' || m.description.length < 8) e.push('description: minstens 8 tekens');
  if (!/^\d+\.\d+\.\d+$/.test(m.version ?? '')) e.push('version: bijvoorbeeld 1.0.0');
  if (!CATEGORIES.includes(m.category)) e.push(`category: een van ${CATEGORIES.join(', ')}`);
  if (!Array.isArray(m.permissions)) e.push('permissions: lijst'); else for (const p of m.permissions) if (!KNOWN.has(p)) e.push(`permissions: "${p}" bestaat niet of is niet toegestaan voor skills`);
  if (!Array.isArray(m.hosts)) e.push('hosts: lijst (leeg als er geen internet nodig is)'); else for (const h of m.hosts) if (typeof h !== 'string' || !/^(\*\.)?[a-z0-9-]+(\.[a-z0-9-]+)*$/i.test(h) || h === '*') e.push(`hosts: "${h}" is geen geldige hostnaam`);
  for (const s of m.secrets ?? []) if (!/^[a-zA-Z]\w{0,39}$/.test(s?.name ?? '') || !Array.isArray(s.hosts) || !s.hosts.length) e.push('secrets: elk geheim heeft name, label en hosts nodig');
  for (const s of m.settings ?? []) if (!/^[a-zA-Z]\w{0,39}$/.test(s?.name ?? '') || !['string', 'number', 'boolean'].includes(s.type)) e.push('settings: elke instelling heeft name, label en type (string, number of boolean) nodig');
  if (!isObj(m.actions) || !Object.keys(m.actions).length) e.push('actions: minstens één actie');
  else for (const [k, a] of Object.entries<any>(m.actions)) {
    if (!/^[a-z][a-z0-9_]{0,30}$/.test(k)) e.push(`actions.${k}: naam met kleine letters, cijfers en _`);
    if (typeof a?.description !== 'string' || a.description.length < 5) e.push(`actions.${k}.description ontbreekt`);
    if (!isObj(a?.params)) e.push(`actions.${k}.params moet een object zijn`); else for (const [p, d] of Object.entries<any>(a.params)) if (!['string', 'number', 'integer', 'boolean', 'array', 'object'].includes(d?.type)) e.push(`actions.${k}.params.${p}.type is ongeldig`);
    for (const r of a?.required ?? []) if (!(r in (a.params ?? {}))) e.push(`actions.${k}.required noemt onbekende parameter ${r}`);
    for (const t of a?.triggers ?? []) for (const v of String(t).matchAll(/\{(\w+)\}/g)) if (!(v[1] in (a.params ?? {}))) e.push(`actions.${k}.triggers gebruikt onbekende parameter {${v[1]}}`);
  }
  return e;
}
export const toolName = (skill: string, action: string): string => `skill_${skill.replace(/-/g, '_')}__${action}`.slice(0, 64);
