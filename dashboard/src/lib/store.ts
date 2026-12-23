import { useEffect, useReducer, useRef } from 'preact/hooks';

export interface Toast { id: number; text: string; kind: 'ok' | 'error' | 'info'; title?: string }
export interface State {
  phase: 'boot' | 'offline' | 'setup' | 'login' | 'ready'; hello: any; user: string; route: string; sub: string; settings: any; status: any; approvals: any[]; toasts: Toast[]; online: boolean; convId: string | null; menu: boolean;
}
export const S: State = { phase: 'boot', hello: null, user: '', route: 'jarvis', sub: '', settings: null, status: null, approvals: [], toasts: [], online: false, convId: null, menu: false };
const subs = new Set<() => void>();
export function set(p: Partial<State>): void { Object.assign(S, p); for (const f of [...subs]) f(); }
/** Re-renders the component when the picked value changes. */
export function useS<T>(pick: (s: State) => T): T {
  const [, bump] = useReducer((n: number) => n + 1, 0), v = pick(S), ref = useRef(v); ref.current = v;
  useEffect(() => { const f = (): void => { if (pick(S) !== ref.current) bump(undefined as never); }; subs.add(f); f(); return () => { subs.delete(f); }; }, []);
  return v;
}

let n = 0;
export function toast(text: string, kind: Toast['kind'] = 'ok', title?: string): void { const x = { id: ++n, text, kind, title }; set({ toasts: [...S.toasts.filter((o) => o.text !== text || o.title !== title).slice(-2), x] }); setTimeout(() => dismiss(x.id), kind === 'error' ? 9000 : title ? 6000 : 2600); }
export function dismiss(id: number): void { set({ toasts: S.toasts.filter((t) => t.id !== id) }); }

let guess: 'nl' | 'en' = 'nl'; try { guess = (localStorage.getItem('jarvis.lang') as 'nl' | 'en') || 'nl'; } catch { /* private mode */ }
export const lang = (): 'nl' | 'en' => S.settings?.general?.language ?? guess;
export const t = (nl: string, en: string): string => (lang() === 'en' ? en : nl);

export function go(route: string, sub = ''): void { location.hash = `#/${route}${sub ? `/${sub}` : ''}`; }
export function readRoute(): void { const [r, ...s] = location.hash.replace(/^#\/?/, '').split('/'); set({ route: r || 'jarvis', sub: decodeURIComponent(s.join('/')), menu: false }); }
