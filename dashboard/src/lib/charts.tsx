import { useRef, useState } from 'preact/hooks';
import { useEffect } from 'preact/hooks';
import { full, num } from './fmt.ts';

function useWidth(): [{ current: HTMLDivElement | null }, number] { const r = useRef<HTMLDivElement>(null), [w, setW] = useState(320); useEffect(() => { const o = new ResizeObserver((e) => setW(Math.max(160, Math.floor(e[0].contentRect.width)))); if (r.current) o.observe(r.current); return () => o.disconnect(); }, []); return [r, w]; }
/** One measure over time with a crosshair. */
export function Line({ data, label, unit = '%', max = 100, h = 96 }: { data: { ts: number; v: number | null }[]; label: string; unit?: string; max?: number; h?: number }) {
  const [ref, w] = useWidth(), [at, setAt] = useState<number | null>(null), d = data.filter((x) => x.v !== null) as { ts: number; v: number }[]; const last = d[d.length - 1], cur = at === null ? last : d[at];
  const top = max || Math.max(1, ...d.map((x) => x.v)) * 1.1, t0 = d[0]?.ts ?? 0, span = Math.max(1, (last?.ts ?? 1) - t0), X = (x: number): number => 2 + ((x - t0) / span) * (w - 8), Y = (v: number): number => h - 2 - (Math.min(v, top) / top) * (h - 10);
  const path = d.map((x, i) => `${i ? 'L' : 'M'}${X(x.ts).toFixed(1)} ${Y(x.v).toFixed(1)}`).join('');
  const move = (e: PointerEvent): void => { if (!d.length) return; const x = e.clientX - (e.currentTarget as Element).getBoundingClientRect().left; let b = 0; d.forEach((p, i) => { if (Math.abs(X(p.ts) - x) < Math.abs(X(d[b].ts) - x)) b = i; }); setAt(b); };
  return <figure class="chart" ref={ref}><figcaption><span>{label}</span><b>{cur ? `${num(cur.v, 1)}${unit}` : '–'}</b><small>{at !== null && cur ? full(cur.ts) : ''}</small></figcaption>
    <svg width={w} height={h} role="img" aria-label={`${label}: ${cur ? num(cur.v, 1) + unit : '–'}`} onPointerMove={move} onPointerLeave={() => setAt(null)}><path d={`M0 ${h - 1.5}H${w}M0 ${Y(top / 2)}H${w}`} class="grid" />{d.length > 1 && <><path d={`${path}L${X(last.ts)} ${h - 2}L${X(t0)} ${h - 2}Z`} class="area" /><path d={path} class="line" /></>}{cur && <>{at !== null && <path d={`M${X(cur.ts)} 0V${h}`} class="cross" />}<circle cx={X(cur.ts)} cy={Y(cur.v)} r="4" class="dot" /></>}</svg></figure>;
}
/** Two stacked parts per day. */
export function DayBars({ days, names, h = 150 }: { days: { day: string; a: number; b: number }[]; names: [string, string]; h?: number }) {
  const [ref, w] = useWidth(), [at, setAt] = useState<number | null>(null), top = Math.max(1, ...days.map((d) => d.a + d.b)), step = w / Math.max(1, days.length), bw = Math.min(22, Math.max(2, step - 3)), H = h - 20, y = (v: number): number => (v / top) * (H - 6), x = at !== null ? days[at] : null;
  const label = (s: string): string => s.slice(8, 10) + '/' + s.slice(5, 7);
  return <figure class="chart" ref={ref}><figcaption class="legend"><i class="k a" />{names[0]}<i class="k b" />{names[1]}<small>{x ? `${label(x.day)}: ${num(x.a)} ${names[0].toLowerCase()}, ${num(x.b)} ${names[1].toLowerCase()}` : ''}</small></figcaption>
    <svg width={w} height={h} role="img" aria-label={names.join(' / ')} onPointerLeave={() => setAt(null)}><path d={`M0 ${H}H${w}`} class="grid" />{days.map((d, i) => { const cx = i * step + step / 2, ya = y(d.a), yb = y(d.b), gap = ya && yb ? 2 : 0; return <g key={d.day} onPointerEnter={() => setAt(i)}><rect x={i * step} y="0" width={step} height={h} fill={at === i ? 'rgba(255,255,255,.05)' : 'transparent'} />{ya > 0 && <rect x={cx - bw / 2} y={H - ya} width={bw} height={ya} rx={Math.min(3, bw / 3)} class="fa" />}{yb > 0 && <rect x={cx - bw / 2} y={H - ya - gap - yb} width={bw} height={yb} rx={Math.min(3, bw / 3)} class="fb" />}{(i === 0 || i === days.length - 1 || (i % Math.ceil(days.length / Math.max(2, w / 70)) === 0 && days.length - i > 2)) && <text x={cx} y={h - 4} text-anchor={i === 0 && days.length > 1 ? 'start' : i === days.length - 1 && i ? 'end' : 'middle'}>{label(d.day)}</text>}</g>; })}</svg></figure>;
}
export function HBars({ rows, unit = '' }: { rows: { name: string; v: number; note?: string }[]; unit?: string }) { const top = Math.max(1, ...rows.map((r) => r.v)); return <div class="hbars">{rows.map((r) => <div key={r.name} title={r.note}><span>{r.name}</span><i><b style={{ width: `${(r.v / top) * 100}%` }} /></i><em>{num(r.v, 1)}{unit}</em></div>)}</div>; }
