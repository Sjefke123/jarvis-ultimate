import { useEffect, useReducer } from 'preact/hooks';
import { Badge, Btn, Pre } from '../lib/ui.tsx';
import { S, set, t } from '../lib/store.ts';
import { act, api, list, useApi } from '../lib/api.ts';
import { ago, num } from '../lib/fmt.ts';
import { V, onVoice } from '../lib/voice.ts';

export function useVoice(): typeof V { const [, b] = useReducer((n: number) => n + 1, 0); useEffect(() => onVoice(() => b(undefined as never)), []); return V; }
export function Orb({ size, onClick, title, state }: { size?: number; onClick?: () => void; title?: string; state?: string }) {
  const v = useVoice(), st = state ?? (v.state === 'listening' ? 'listen' : v.state === 'speaking' ? 'speak' : v.state === 'thinking' || v.state === 'connecting' ? 'busy' : ''), style = { ...(size ? { '--o': `${size}px` } : {}), '--l': String(v.level) } as any;
  const g = <svg viewBox="0 0 120 120" aria-hidden="true"><circle class="r1" cx="60" cy="60" r="56" /><circle class="r2" cx="60" cy="60" r="47" /><circle class="r3" cx="60" cy="60" r="38" /><circle class="core" cx="60" cy="60" r="15" /></svg>;
  return onClick ? <button type="button" class={`orb ${st}`} style={style} onClick={onClick} title={title} aria-label={title}>{g}</button> : <div class={`orb ${st}`} style={style}>{g}</div>;
}

export const RISK: Record<string, [string, string, '' | 'warn' | 'bad' | 'ok']> = { low: ['Laag risico', 'Low risk', 'ok'], medium: ['Let op', 'Take care', ''], high: ['Hoog risico', 'High risk', 'warn'], critical: ['Gevaarlijk', 'Dangerous', 'bad'] };
export const RiskBadge = ({ risk }: { risk: string }) => { const r = RISK[risk] ?? RISK.medium; return <Badge kind={r[2]}>{t(r[0], r[1])}</Badge>; };
export async function loadApprovals(): Promise<void> { try { const r = await api.get('/api/approvals'); set({ approvals: r.pending ?? [] }); } catch { /* shown by the connection banner */ } }
export async function decide(id: string, approve: boolean, scope: 'once' | 'run' | 'always'): Promise<void> { await act(() => api.post(`/api/approvals/${id}`, { approve, scope })); set({ approvals: S.approvals.filter((a) => a.id !== id) }); void loadApprovals(); }
export function Approval({ a }: { a: any }) {
  return <div class={`risk ${a.risk}`}><div class="row wrap"><b>{a.title}</b><RiskBadge risk={a.risk} /></div><small>{actorName(a.actor)} · {a.label ?? a.permission} · {ago(a.ts ?? a.created_at)}</small>{a.detail && a.detail !== a.title && <Pre max={240}>{a.detail}</Pre>}
    <div class="row wrap"><Btn kind="primary" icon="check" onClick={() => decide(a.id, true, 'once')}>{t('Eén keer toestaan', 'Allow once')}</Btn>{a.run_id && a.risk !== 'critical' && <Btn onClick={() => decide(a.id, true, 'run')}>{t('Voor deze opdracht', 'For this task')}</Btn>}{a.canAlways && <Btn onClick={() => decide(a.id, true, 'always')}>{t('Altijd toestaan', 'Always allow')}</Btn>}<Btn kind="danger" icon="x" onClick={() => decide(a.id, false, 'once')}>{t('Weigeren', 'Deny')}</Btn></div></div>;
}
export const actorName = (a: string): string => { const [k, i] = String(a ?? '').split(':'); return { user: t('Jij', 'You'), agent: 'Agent', skill: 'Skill', automation: t('Automatisering', 'Automation'), system: 'JARVIS' }[k] ? `${{ user: t('Jij', 'You'), agent: 'Agent', skill: 'Skill', automation: t('Automatisering', 'Automation'), system: 'JARVIS' }[k]}${i && k !== 'user' ? ` ${i}` : ''}` : a; };
export const parse = (x: any): any => { if (typeof x !== 'string') return x; try { return JSON.parse(x); } catch { return x; } };
export const speed = (n?: number | null): string => (n ? `${num(n, n < 10 ? 1 : 0)} ${t('tokens/s', 'tokens/s')}` : '');
export function ScanView({ check, manifest, test }: { check: any; manifest: any; test?: any }) {
  const s = check?.scan, defs = list(useApi('/api/permissions').data?.defs); if (!s) return null; const may = (id: string): string => { const d = defs.find((x: any) => x.id === id); return d ? t(d.nl, d.en) : id; }; return <div class="stack tight"><div class="row wrap"><Badge kind={s.verdict === 'veilig' ? 'ok' : s.verdict === 'let op' ? 'warn' : 'bad'} icon="shield">{t('Veiligheid', 'Safety')}: {s.verdict}</Badge>{test && <Badge kind={test.ok ? 'ok' : 'bad'} icon={test.ok ? 'check' : 'x'}>{test.passed}/{test.total} {t('tests geslaagd', 'tests passed')}</Badge>}</div>
    <p class="muted">{t('Mag', 'May')}: {manifest?.permissions?.length ? manifest.permissions.map(may).join(', ') : t('niets bijzonders', 'nothing special')}. Internet: {manifest?.hosts?.length ? manifest.hosts.join(', ') : t('nee', 'no')}.</p>
    {[...(check.problems ?? []), ...(check.conflicts ?? [])].map((x: string) => <p key={x} class="warn-text">{x}</p>)}{s.findings?.map((f: any, i: number) => <p key={i} class={f.level === 'gevaar' ? 'bad-text' : f.level === 'let op' ? 'warn-text' : 'muted'}>{f.text}{f.line ? ` (${t('regel', 'line')} ${f.line})` : ''}</p>)}{test?.results?.filter((r: any) => !r.ok).map((r: any) => <p key={r.name} class="bad-text">{r.name}: {r.error}</p>)}</div>;
}
