import type { ComponentChildren } from 'preact';
import { Copy } from './ui.tsx';

/** Small Markdown renderer. Builds elements, never HTML text, so an answer cannot inject anything. */
const INLINE = /(`[^`\n]+`)|(\*\*[^\n]+?\*\*)|(__[^\n]+?__)|(\*[^*\s][^*\n]*\*)|(~~[^\n]+?~~)|(!?\[[^\]\n]*\]\([^)\s]+(?:\s+"[^"]*")?\))|(https?:\/\/[^\s<>()\]]+[^\s<>()\].,;:!?'"])/g;
function inline(s: string): ComponentChildren[] {
  const out: ComponentChildren[] = []; let at = 0;
  for (const m of s.matchAll(INLINE)) { const x = m[0]; if (m.index! > at) out.push(s.slice(at, m.index)); at = m.index! + x.length;
    if (m[1]) out.push(<code>{x.slice(1, -1)}</code>); else if (m[2] || m[3]) out.push(<strong>{inline(x.slice(2, -2))}</strong>); else if (m[4]) out.push(<em>{inline(x.slice(1, -1))}</em>); else if (m[5]) out.push(<s>{x.slice(2, -2)}</s>);
    else { const l = m[6] ? /^!?\[([^\]]*)\]\(([^)\s]+)/.exec(x)! : null, url = l ? l[2] : x; out.push(/^(https?:|mailto:)/i.test(url) ? <a href={url} target="_blank" rel="noreferrer noopener">{l ? l[1] || url : x}</a> : l ? l[1] : x); } }
  if (at < s.length) out.push(s.slice(at)); return out;
}
const lines = (s: string): ComponentChildren[] => s.split('\n').flatMap((l, i) => (i ? [<br />, ...inline(l)] : inline(l)));
interface Item { text: string[]; kids: string[] }
export function Md({ text }: { text: string }) {
  const out: ComponentChildren[] = [], L = text.replace(/\r/g, '').split('\n'); let i = 0;
  while (i < L.length) {
    const l = L[i]; let m: RegExpExecArray | null;
    if (!l.trim()) { i++; continue; }
    if ((m = /^\s*(```|~~~)\s*([\w+#.-]*)/.exec(l))) { const body: string[] = []; i++; while (i < L.length && !L[i].trim().startsWith(m[1])) body.push(L[i++]); i++; const c = body.join('\n'); out.push(<div class="codebox"><div><span>{m[2] || 'tekst'}</span><Copy text={c} /></div><pre>{c}</pre></div>); continue; }
    if ((m = /^(#{1,6})\s+(.*)/.exec(l))) { out.push(m[1].length < 3 ? <h3>{inline(m[2])}</h3> : <h4>{inline(m[2])}</h4>); i++; continue; }
    if (/^\s*([-*_])(\s*\1){2,}\s*$/.test(l)) { out.push(<hr />); i++; continue; }
    if (/^\s*>/.test(l)) { const b: string[] = []; while (i < L.length && /^\s*>/.test(L[i])) b.push(L[i++].replace(/^\s*>\s?/, '')); out.push(<blockquote><Md text={b.join('\n')} /></blockquote>); continue; }
    if (l.includes('|') && /^\s*\|?\s*:?-{2,}:?\s*(\|\s*:?-{2,}:?\s*)*\|?\s*$/.test(L[i + 1] ?? '')) { const cells = (r: string): string[] => r.trim().replace(/^\||\|$/g, '').split('|').map((x) => x.trim()), h = cells(l), rows: string[][] = []; i += 2; while (i < L.length && L[i].includes('|') && L[i].trim()) rows.push(cells(L[i++])); out.push(<div class="table"><table><thead><tr>{h.map((x) => <th>{inline(x)}</th>)}</tr></thead><tbody>{rows.map((r) => <tr>{h.map((_, k) => <td>{inline(r[k] ?? '')}</td>)}</tr>)}</tbody></table></div>); continue; }
    if ((m = /^(\s*)([-*+]|\d+[.)])\s+(.*)/.exec(l))) { const base = m[1].length, ord = /\d/.test(m[2]), start = parseInt(m[2]) || 1, items: Item[] = []; while (i < L.length) { const x = /^(\s*)([-*+]|\d+[.)])\s+(.*)/.exec(L[i]); if (x && x[1].length <= base + 1) { if (/\d/.test(x[2]) !== ord) break; items.push({ text: [x[3]], kids: [] }); i++; } else if (items.length && (/^\s{2,}\S/.test(L[i]) || (!L[i].trim() && /^\s{2,}\S|^\s*([-*+]|\d+[.)])\s/.test(L[i + 1] ?? '')))) { const it = items[items.length - 1]; if (x || it.kids.length) it.kids.push(L[i].slice(Math.min(base + 2, L[i].search(/\S|$/)))); else if (L[i].trim()) it.text.push(L[i].trim()); i++; } else break; }
      const li = items.map((it) => { const c = /^\[([ xX])\]\s+(.*)/.exec(it.text[0]); return <li class={c ? 'check' : ''}>{c && <input type="checkbox" checked={c[1] !== ' '} disabled />}{lines((c ? [c[2], ...it.text.slice(1)] : it.text).join('\n'))}{it.kids.length ? <Md text={it.kids.join('\n')} /> : null}</li>; }); out.push(ord ? <ol start={start}>{li}</ol> : <ul>{li}</ul>); continue; }
    const p: string[] = []; while (i < L.length && L[i].trim() && !/^\s*(```|~~~|#{1,6}\s|>)|^\s*([-*+]|\d+[.)])\s/.test(L[i])) p.push(L[i++]); if (!p.length) p.push(L[i++]); out.push(<p>{lines(p.join('\n'))}</p>);
  }
  return <div class="md">{out}</div>;
}
