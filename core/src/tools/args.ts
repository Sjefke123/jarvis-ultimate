import { isObj } from '../lib/util.ts';

export interface Param { type: 'string' | 'number' | 'integer' | 'boolean' | 'array' | 'object'; description?: string; enum?: string[]; items?: any; default?: unknown; minimum?: number; maximum?: number; properties?: any }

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
