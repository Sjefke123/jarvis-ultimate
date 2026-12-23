import type { ComponentChildren, JSX } from 'preact';
import { useEffect, useLayoutEffect, useRef, useState } from 'preact/hooks';
import { render } from 'preact';
import { Icon } from './icons.tsx';
import { S, dismiss, go, t, useS } from './store.ts';
import type { Loaded } from './api.ts';

type Kids = { children?: ComponentChildren };
const cx = (...a: (string | false | null | undefined)[]): string => a.filter(Boolean).join(' ');

export function Btn({ icon, kind = '', small, title, onClick, disabled, children, type = 'button', active }: Kids & { icon?: string; kind?: '' | 'primary' | 'danger' | 'ghost'; small?: boolean; title?: string; onClick?: (e: MouseEvent) => unknown; disabled?: boolean; type?: 'button' | 'submit'; active?: boolean }) {
  const [busy, setBusy] = useState(false), alive = useRef(true); useEffect(() => { alive.current = true; return () => { alive.current = false; }; }, []);
  return <button type={type} title={title} aria-label={children ? undefined : title} aria-pressed={active} disabled={disabled || busy} aria-busy={busy} class={cx('btn', kind, small && 'small', !children && 'square', active && 'on')} onClick={(e) => { const r = onClick?.(e as any); if (r instanceof Promise) { setBusy(true); r.finally(() => { if (alive.current) setBusy(false); }).catch(() => undefined); } }}>
    {busy ? <span class="spin" /> : icon ? <Icon n={icon} s={small ? 16 : 18} /> : null}{children && <span>{children}</span>}</button>;
}
export function Page({ title, sub, actions, tabs, children, wide }: Kids & { title: string; sub?: ComponentChildren; actions?: ComponentChildren; tabs?: ComponentChildren; wide?: boolean }) {
  useEffect(() => { document.title = `${title} · JARVIS`; }, [title]);
  return <div class={cx('page', wide && 'wide')}><header class="page-head"><div class="page-title"><h1>{title}</h1>{sub && <p>{sub}</p>}</div>{actions && <div class="row wrap">{actions}</div>}</header>{tabs}{children}</div>;
}
export function Tabs({ route, items, value }: { route: string; items: [string, string, number?][]; value: string }) {
  const nav = useRef<HTMLElement>(null); useEffect(() => { const n = nav.current, b = n?.querySelector<HTMLElement>('.on'); if (n && b) n.scrollLeft = b.offsetLeft - (n.clientWidth - b.offsetWidth) / 2; }, [value]);
  return <nav class="tabs" ref={nav}>{items.map(([id, name, n]) => <button key={id} type="button" class={value === id ? 'on' : ''} aria-current={value === id ? 'page' : undefined} onClick={() => go(route, id)}>{name}{!!n && <b>{n}</b>}</button>)}</nav>;
}
export function Card({ title, icon, actions, children, c, id }: Kids & { title?: ComponentChildren; icon?: string; actions?: ComponentChildren; c?: string; id?: string }) {
  return <section class={cx('card', c)} id={id}>{(title || actions) && <header><h2>{icon && <Icon n={icon} s={18} />}{title}</h2>{actions && <div class="row">{actions}</div>}</header>}{children}</section>;
}
export function Empty({ icon = 'info', title, children, action }: Kids & { icon?: string; title: string; action?: ComponentChildren }) { return <div class="empty"><Icon n={icon} s={28} /><h3>{title}</h3>{children && <p>{children}</p>}{action}</div>; }
export function Load<T>({ of, children, lines = 3 }: { of: Loaded<T>; children: (d: T) => ComponentChildren; lines?: number }) {
  if (of.data === undefined) return of.error ? <Empty icon="alert" title={t('Laden lukt niet', 'Could not load')} action={<Btn icon="refresh" onClick={of.reload}>{t('Opnieuw proberen', 'Try again')}</Btn>}>{of.error}</Empty> : <div class="skel" aria-busy="true">{Array.from({ length: lines }, (_, i) => <i key={i} />)}</div>;
  return <>{children(of.data)}</>;
}
export function Badge({ kind = '', children, title, icon }: Kids & { kind?: '' | 'ok' | 'warn' | 'bad' | 'info'; title?: string; icon?: string }) { return <span class={cx('badge', kind)} title={title}>{icon && <Icon n={icon} s={13} />}{children}</span>; }
/** Always states where a model runs. */
export const Where = ({ local }: { local?: boolean | null }) => (local ? <Badge kind="ok" icon="lock">{t('Lokaal', 'Local')}</Badge> : <Badge kind="info" icon="cloud">Online</Badge>);
export function Meter({ label, value, text, warn = 80, bad = 92 }: { label: string; value: number | null | undefined; text?: string; warn?: number; bad?: number }) {
  const v = value ?? 0, k = v >= bad ? 'bad' : v >= warn ? 'warn' : ''; return <div class="meter"><div><span>{label}</span><b>{text ?? (value === null || value === undefined ? '–' : `${Math.round(v)}%`)}</b></div><div class="bar" role="meter" aria-label={label} aria-valuenow={Math.round(v)} aria-valuemin={0} aria-valuemax={100}><i class={k} style={{ width: `${Math.min(100, Math.max(0, v))}%` }} /></div></div>;
}
export const Stat = ({ label, value, hint }: { label: string; value: ComponentChildren; hint?: ComponentChildren }) => <div class="stat"><span>{label}</span><b>{value}</b>{hint && <small>{hint}</small>}</div>;

export function Field({ label, hint, children, wide }: Kids & { label: string; hint?: ComponentChildren; wide?: boolean }) { return <label class={cx('field', wide && 'span')}><span>{label}</span>{children}{hint && <small>{hint}</small>}</label>; }
type InP = Omit<JSX.IntrinsicElements['input'], 'onChange' | 'value'> & { value: string | number; onChange: (v: string) => void };
export const Input = ({ value, onChange, ...r }: InP) => <input {...(r as any)} value={value} onInput={(e) => onChange((e.target as HTMLInputElement).value)} />;
export const Area = ({ value, onChange, rows = 4, mono, placeholder, label }: { value: string; onChange: (v: string) => void; rows?: number; mono?: boolean; placeholder?: string; label?: string }) => <textarea rows={rows} class={mono ? 'mono' : ''} aria-label={label} placeholder={placeholder} value={value} onInput={(e) => onChange((e.target as HTMLTextAreaElement).value)} spellcheck={!mono} />;
export function Select({ value, onChange, options, label, disabled }: { value: string; onChange: (v: string) => void; options: [string, string][]; label?: string; disabled?: boolean }) { return <span class="select"><select disabled={disabled} aria-label={label} value={value} onChange={(e) => onChange((e.target as HTMLSelectElement).value)}>{!options.some((o) => o[0] === value) && <option value={value}>{value || '–'}</option>}{options.map(([v, n]) => <option key={v} value={v}>{n}</option>)}</select><Icon n="down" s={16} /></span>; }
export function Toggle({ on, onChange, label, hint, disabled }: { on: boolean; onChange: (v: boolean) => unknown; label?: string; hint?: ComponentChildren; disabled?: boolean }) {
  const b = <button type="button" role="switch" aria-checked={on} aria-label={label} disabled={disabled} class={cx('toggle', on && 'on')} onClick={(e) => { e.stopPropagation(); onChange(!on); }}><i /></button>;
  return hint === undefined && !label ? b : hint === undefined ? b : <div class="toggle-row"><div><span>{label}</span>{hint && <small>{hint}</small>}</div>{b}</div>;
}
/** Slider or number that saves when the user lets go. */
export function Range({ value, min, max, step = 1, onChange, fmt, label }: { value: number; min: number; max: number; step?: number; onChange: (v: number) => void; fmt?: (v: number) => string; label: string }) {
  const [v, setV] = useState(value); useEffect(() => setV(value), [value]);
  return <span class="range"><input type="range" aria-label={label} min={min} max={max} step={step} value={v} onInput={(e) => setV(+(e.target as HTMLInputElement).value)} onChange={(e) => onChange(+(e.target as HTMLInputElement).value)} /><output>{fmt ? fmt(v) : v}</output></span>;
}
/** Text that saves on blur or Enter. */
export function LazyInput({ value, onSave, type = 'text', placeholder, min, max, label }: { value: string | number; onSave: (v: string) => void; type?: 'text' | 'number' | 'time' | 'password' | 'url'; placeholder?: string; min?: number; max?: number; label?: string }) { const [v, setV] = useState(String(value)); useEffect(() => setV(String(value)), [value]); return <input {...({ type } as any)} aria-label={label} min={min} max={max} placeholder={placeholder} value={v} onInput={(e) => setV((e.target as HTMLInputElement).value)} onKeyDown={(e) => { if (e.key === 'Enter') (e.target as HTMLInputElement).blur(); }} onBlur={() => { if (v !== String(value)) onSave(v); }} />; }

export function Modal({ title, onClose, children, foot, wide }: Kids & { title: string; onClose: () => void; foot?: ComponentChildren; wide?: boolean }) {
  const box = useRef<HTMLDivElement>(null);
  useLayoutEffect(() => { const old = document.activeElement as HTMLElement | null, f = box.current?.querySelector<HTMLElement>('input:not([type=hidden]),textarea,select,.modal-body button,.modal-foot .primary') ?? box.current; f?.focus({ preventScroll: true }); document.body.classList.add('locked'); return () => { if (document.querySelectorAll('.veil').length <= 1) document.body.classList.remove('locked'); old?.focus?.({ preventScroll: true }); }; }, []);
  const key = (e: KeyboardEvent): void => { if (e.key === 'Escape') { e.stopPropagation(); onClose(); } if (e.key === 'Tab') { const f = [...box.current!.querySelectorAll<HTMLElement>('button:not(:disabled),input,select,textarea,a[href],summary')].filter((x) => x.offsetParent); if (!f.length) return; const a = f[0], z = f[f.length - 1]; if (e.shiftKey && document.activeElement === a) { e.preventDefault(); z.focus(); } else if (!e.shiftKey && document.activeElement === z) { e.preventDefault(); a.focus(); } } };
  return <div class="veil" onMouseDown={(e) => { if (e.target === e.currentTarget) onClose(); }} onKeyDown={key}><div class={cx('modal', wide && 'wide')} role="dialog" aria-modal="true" aria-label={title} tabIndex={-1} ref={box}><header><h2>{title}</h2><Btn kind="ghost" icon="x" title={t('Sluiten', 'Close')} onClick={onClose} /></header><div class="modal-body">{children}</div>{foot && <footer class="modal-foot">{foot}</footer>}</div></div>;
}
/** Asks a yes/no question in the app's own style. */
export function confirm(title: string, text: string, yes: string, danger = true): Promise<boolean> {
  return new Promise((ok) => { const el = document.createElement('div'); document.body.append(el); const end = (v: boolean): void => { render(null, el); el.remove(); ok(v); }; render(<Modal title={title} onClose={() => end(false)} foot={<><Btn onClick={() => end(false)}>{t('Annuleren', 'Cancel')}</Btn><Btn kind={danger ? 'danger' : 'primary'} onClick={() => end(true)}>{yes}</Btn></>}><p>{text}</p></Modal>, el); });
}
export function Toasts() { const list = useS((s) => s.toasts); return <div class="toasts" role="status" aria-live="polite">{list.map((x) => <div key={x.id} class={`toast ${x.kind}`}><Icon n={x.kind === 'error' ? 'alert' : x.kind === 'info' ? 'bell' : 'check'} s={18} /><div>{x.title && <b>{x.title}</b>}<span>{x.text}</span></div><button type="button" aria-label={t('Sluiten', 'Close')} onClick={() => dismiss(x.id)}><Icon n="x" s={15} /></button></div>)}</div>; }
export function Copy({ text, label }: { text: string; label?: string }) { const [ok, setOk] = useState(false); return <Btn small kind="ghost" icon={ok ? 'check' : 'copy'} title={t('Kopiëren', 'Copy')} onClick={async () => { try { await navigator.clipboard.writeText(text); } catch { const a = document.createElement('textarea'); a.value = text; document.body.append(a); a.select(); document.execCommand('copy'); a.remove(); } setOk(true); setTimeout(() => setOk(false), 1500); }}>{label}</Btn>; }
export const Pre = ({ children, max }: { children: string; max?: number }) => <pre class="code" style={max ? { maxHeight: `${max}px` } : undefined}>{children}</pre>;
export const Fold = ({ title, children, open }: Kids & { title: ComponentChildren; open?: boolean }) => <details class="fold" open={open}><summary><Icon n="right" s={16} />{title}</summary><div>{children}</div></details>;
export function Search({ value, onChange, placeholder }: { value: string; onChange: (v: string) => void; placeholder: string }) { return <span class="search"><Icon n="search" s={17} /><input type="search" value={value} aria-label={placeholder} placeholder={placeholder} onInput={(e) => onChange((e.target as HTMLInputElement).value)} /></span>; }
export function useDebounce<T>(v: T, ms = 250): T { const [x, setX] = useState(v); useEffect(() => { const h = setTimeout(() => setX(v), ms); return () => clearTimeout(h); }, [v]); return x; }
export const Chips = ({ value, onChange, items }: { value: string; onChange: (v: string) => void; items: [string, string][] }) => <div class="chips">{items.map(([v, n]) => <button type="button" key={v} class={v === value ? 'on' : ''} aria-pressed={v === value} onClick={() => onChange(v)}>{n}</button>)}</div>;
void S;

/** Form for the parameters of a tool or skill action. */
export function ParamForm({ params, required = [], value, onChange }: { params: Record<string, any>; required?: string[]; value: Record<string, any>; onChange: (v: Record<string, any>) => void }) {
  const put = (k: string, v: any): void => { const n = { ...value }; if (v === '' || v === undefined) delete n[k]; else n[k] = v; onChange(n); };
  return <div class="form">{Object.entries(params ?? {}).map(([k, p]) => { const v = value[k], label = `${k}${required.includes(k) ? ' *' : ''}`; if (p.type === 'boolean') return <Toggle key={k} label={label} hint={p.description ?? ''} on={!!(v ?? p.default)} onChange={(x) => put(k, x)} />;
    return <Field key={k} label={label} hint={p.description} wide={p.type === 'object' || p.type === 'array'}>{p.enum ? <Select value={String(v ?? p.default ?? '')} onChange={(x) => put(k, x)} options={[['', '–'], ...p.enum.map((x: string): [string, string] => [x, x])]} /> : p.type === 'object' || p.type === 'array' ? <JsonInput value={v} onChange={(x) => put(k, x)} placeholder={p.type === 'array' ? '["…"]' : '{"…": "…"}'} /> : <Input type={p.type === 'number' || p.type === 'integer' ? 'number' : 'text'} step={p.type === 'number' ? 'any' : undefined} min={p.minimum} max={p.maximum} placeholder={p.default !== undefined ? String(p.default) : ''} value={v ?? ''} onChange={(x) => put(k, x === '' ? '' : p.type === 'number' || p.type === 'integer' ? +x : x)} />}</Field>; })}</div>;
}
export function JsonInput({ value, onChange, placeholder }: { value: any; onChange: (v: any) => void; placeholder?: string }) { const [s, setS] = useState(value === undefined ? '' : JSON.stringify(value, null, 1)), [bad, setBad] = useState(false); return <><textarea class="mono" rows={3} placeholder={placeholder} value={s} onInput={(e) => { const x = (e.target as HTMLTextAreaElement).value; setS(x); if (!x.trim()) { setBad(false); onChange(''); return; } try { onChange(JSON.parse(x)); setBad(false); } catch { setBad(true); } }} />{bad && <small class="bad-text">{t('Dit is nog geen geldige JSON.', 'This is not valid JSON yet.')}</small>}</>; }
