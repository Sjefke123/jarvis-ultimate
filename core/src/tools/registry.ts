import type { Bus } from '../lib/bus.ts';
import type { Audit } from '../security/audit.ts';
import { PermissionDenied, type Actor, type Permissions, type Risk } from '../security/permissions.ts';
import { redact } from '../lib/log.ts';
import { errMsg, isObj, truncate, withTimeout } from '../lib/util.ts';
import { stem, words } from '../memory/vector.ts';
import type { ToolSpec } from '../ai/types.ts';

export interface Param { type: 'string' | 'number' | 'integer' | 'boolean' | 'array' | 'object'; description?: string; enum?: string[]; items?: any; default?: unknown; minimum?: number; maximum?: number; properties?: any }
export interface ToolCtx { actor: Actor; runId: string; signal: AbortSignal; agent: string; convId?: string; projectId?: string | null; depth: number; /** Upper bound for a skill: only these permissions, whatever the user's policy says. */ only?: Set<string>; emit(event: string, data: any): void }
export interface Need { permission: string; title: string; detail?: string; risk?: Risk }
export interface Tool {
  name: string; group: string; nl: string; en: string; /** Shown to the model. */ desc: string; params: Record<string, Param>; required?: string[];
  /** Permission checks that must pass before `run`; a function can look at the arguments first. */
  need: string | null | ((a: any, c: ToolCtx) => Need[] | Promise<Need[]>);
  readonly?: boolean; timeoutMs?: number; say?(a: any): string; run(a: any, c: ToolCtx): Promise<unknown> | unknown;
}
export interface ToolResult { ok: boolean; output: string; data?: unknown; error?: string; denied?: boolean; ms: number }

/** Validates and gently repairs arguments written by a model. Returns readable problems so the model can correct itself. */
export function checkArgs(params: Record<string, Param>, required: string[] = [], raw: unknown): { args: any; problems: string[] } {
  const problems: string[] = [], src = isObj(raw) ? raw : {}, args: any = {};
  for (const [k, p] of Object.entries(params)) {
    let v = src[k];
    if (v === undefined || v === null || (v === '' && p.type !== 'string')) { if (p.default !== undefined) args[k] = p.default; else if (required.includes(k)) problems.push(`"${k}" ontbreekt (${p.description ?? p.type})`); continue; }
    if ((p.type === 'number' || p.type === 'integer') && typeof v === 'string' && v.trim() !== '' && !isNaN(+v)) v = +v;
    if (p.type === 'integer' && typeof v === 'number') v = Math.round(v);
    if (p.type === 'boolean' && typeof v === 'string') v = /^(true|ja|yes|1)$/i.test(v);
    if (p.type === 'string' && (typeof v === 'number' || typeof v === 'boolean')) v = String(v);
    if (p.type === 'array' && typeof v === 'string') { try { const j = JSON.parse(v); v = Array.isArray(j) ? j : [v]; } catch { v = v.split(',').map((x: string) => x.trim()).filter(Boolean); } }
    if (p.type === 'object' && typeof v === 'string') { try { v = JSON.parse(v); } catch { /* reported below */ } }
    const good = p.type === 'array' ? Array.isArray(v) : p.type === 'object' ? isObj(v) : p.type === 'integer' ? typeof v === 'number' : typeof v === p.type;
    if (!good) { problems.push(`"${k}" moet van het type ${p.type} zijn`); continue; }
    if (p.enum && !p.enum.includes(v)) { const hit = p.enum.find((e) => e.toLowerCase() === String(v).toLowerCase()); if (hit) v = hit; else { problems.push(`"${k}" moet een van deze zijn: ${p.enum.join(', ')}`); continue; } }
    if (typeof v === 'number') { if (p.minimum !== undefined && v < p.minimum) v = p.minimum; if (p.maximum !== undefined && v > p.maximum) v = p.maximum; }
    args[k] = v;
  }
  return { args, problems };
}

export class Tools {
  private map = new Map<string, Tool>(); private dynamic: (() => Tool[])[] = [];
  private perms: Permissions; private audit: Audit; private bus: Bus;
  constructor(perms: Permissions, audit: Audit, bus: Bus) { this.perms = perms; this.audit = audit; this.bus = bus; }

  add(...tools: Tool[]): void { for (const t of tools) { if (this.map.has(t.name)) throw new Error(`Tool ${t.name} bestaat al`); this.map.set(t.name, t); } }
  /** Tools that come and go at runtime, such as skills and MCP servers. */
  addSource(fn: () => Tool[]): void { this.dynamic.push(fn); }
  all(): Tool[] { return [...this.map.values(), ...this.dynamic.flatMap((f) => f())]; }
  get(name: string): Tool | undefined { return this.map.get(name) ?? this.dynamic.flatMap((f) => f()).find((t) => t.name === name); }
  spec(t: Tool): ToolSpec { return { name: t.name, description: t.desc, parameters: { type: 'object', properties: Object.fromEntries(Object.entries(t.params).map(([k, { default: _d, ...p }]) => [k, p])), required: t.required ?? [] } }; }

  /** The tools an agent may use, reduced to the most relevant ones when the model is small. */
  pick(groups: string[], text: string, max: number, always: string[] = []): Tool[] {
    const all = this.all().filter((t) => groups.includes('*') || groups.includes(t.group) || always.includes(t.name));
    if (all.length <= max) return all;
    const q = new Set(words(text).map(stem));
    const score = (t: Tool): number => {
      if (always.includes(t.name)) return 100;
      const w = words(`${t.name.replace(/_/g, ' ')} ${t.nl} ${t.en} ${t.desc}`).map(stem);
      let s = 0; for (const x of q) if (w.some((y) => y === x || (x.length > 4 && (y.startsWith(x) || x.startsWith(y))))) s += 3;
      if (!s && t.name.startsWith('skill_')) return -1; // an unrelated skill only confuses the model and costs tokens
      return s + (groups.length - groups.indexOf(t.group)) * 0.2 + (t.readonly ? 0.3 : 0);
    };
    return all.map((t) => ({ t, s: score(t) })).filter((x) => x.s >= 0).sort((a, b) => b.s - a.s).slice(0, max).map((x) => x.t);
  }

  async call(name: string, raw: unknown, c: ToolCtx): Promise<ToolResult> {
    const t0 = performance.now(), ms = () => Math.round(performance.now() - t0), t = this.get(name);
    if (!t) return { ok: false, output: `De tool "${name}" bestaat niet.`, error: 'onbekende tool', ms: ms() };
    const { args, problems } = checkArgs(t.params, t.required, raw);
    if (problems.length) return { ok: false, output: `Ongeldige argumenten voor ${name}: ${problems.join('; ')}.`, error: problems.join('; '), ms: ms() };
    const who = `${c.actor.type}:${c.actor.id}`, title = t.say?.(args) ?? t.nl;
    try {
      const needs: Need[] = typeof t.need === 'string' ? [{ permission: t.need, title }] : t.need ? await t.need(args, c) : [];
      for (const n of needs) if (c.only && !c.only.has(n.permission)) throw new PermissionDenied(`De permissie ${n.permission} is niet aangevraagd in het manifest.`);
      for (const n of needs) await this.perms.require({ actor: c.actor, permission: n.permission, title: n.title, detail: n.detail ?? preview(args), risk: n.risk, runId: c.runId, signal: c.signal });
      if (c.signal.aborted) throw new Error('Afgebroken');
      const data = await withTimeout(Promise.resolve(t.run(args, c)), t.timeoutMs ?? 120_000, title);
      const output = truncate(redact(typeof data === 'string' ? data : JSON.stringify(data ?? 'Klaar.', null, 1)), 14_000);
      if (!t.readonly) this.audit.add(who, `tool.${name}`, title, 'ok');
      this.bus.emit('tool.done', { name, ok: true, actor: who, ms: ms() });
      return { ok: true, output, data, ms: ms() };
    } catch (e) {
      const denied = e instanceof PermissionDenied, msg = redact(errMsg(e));
      if (!denied) this.audit.add(who, `tool.${name}`, title, 'mislukt', msg);
      this.bus.emit('tool.done', { name, ok: false, denied, actor: who, error: msg, ms: ms() });
      return { ok: false, denied, output: denied ? `${msg} Probeer dit niet opnieuw via een andere weg; vertel de gebruiker wat er niet kon.` : `Mislukt: ${msg}`, error: msg, ms: ms() };
    }
  }
}
export function preview(args: any): string { return Object.entries(args).map(([k, v]) => `${k}: ${typeof v === 'string' ? v : JSON.stringify(v)}`).join('\n').slice(0, 5000); }
