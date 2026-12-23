import { HttpError } from '../lib/http.ts';

/** Cron with five fields: minute hour day month weekday. Supports *, lists, ranges and steps. */
export function parseCron(expr: string): Set<number>[] {
  const f = expr.trim().split(/\s+/); if (f.length !== 5) throw new HttpError(400, `“${expr}” is geen geldig schema (5 velden nodig).`);
  const lim: [number, number][] = [[0, 59], [0, 23], [1, 31], [1, 12], [0, 7]];
  return f.map((x, i) => {
    const out = new Set<number>(), [lo, hi] = lim[i];
    for (const p of x.split(',')) {
      const m = /^(\*|\d+)(?:-(\d+))?(?:\/(\d+))?$/.exec(p); if (!m) throw new HttpError(400, `Ongeldig veld in schema: ${p}`);
      const a = m[1] === '*' ? lo : +m[1], b = m[1] === '*' ? hi : m[2] ? +m[2] : m[3] ? hi : a, s = m[3] ? +m[3] : 1;
      if (a < lo || b > hi || a > b || s < 1) throw new HttpError(400, `Waarde buiten bereik in schema: ${p}`);
      for (let n = a; n <= b; n += s) out.add(i === 4 ? n % 7 : n);
    }
    return out;
  });
}
export function nextCron(expr: string, from = Date.now()): number | null {
  const [mi, ho, dom, mo, dow] = parseCron(expr), [, , fd, , fw] = expr.trim().split(/\s+/), d = new Date(from); d.setSeconds(0, 0); d.setMinutes(d.getMinutes() + 1);
  const day = (x: Date): boolean => { const a = dom.has(x.getDate()), b = dow.has(x.getDay()); return fd !== '*' && fw !== '*' ? a || b : a && b; };
  for (let i = 0; i < 100_000; i++) {
    if (!mo.has(d.getMonth() + 1)) { d.setMonth(d.getMonth() + 1, 1); d.setHours(0, 0); if (d.getTime() - from > 5 * 366 * 86400_000) return null; continue; }
    if (!day(d)) { d.setDate(d.getDate() + 1); d.setHours(0, 0); continue; }
    if (!ho.has(d.getHours())) { const b = d.getTime(); d.setMinutes(0); d.setHours(d.getHours() + 1); if (d.getTime() <= b) d.setTime(b + 3600_000); continue; }
    if (!mi.has(d.getMinutes())) { d.setMinutes(d.getMinutes() + 1); continue; }
    return d.getTime();
  }
  return null;
}

export type When = { type: 'at'; ts: number } | { type: 'cron'; expr: string } | { type: 'interval'; minutes: number };
const NUM: Record<string, number> = { een: 1, één: 1, one: 1, a: 1, an: 1, twee: 2, two: 2, drie: 3, three: 3, vier: 4, four: 4, vijf: 5, five: 5, zes: 6, zeven: 7, acht: 8, negen: 9, tien: 10, ten: 10, vijftien: 15, fifteen: 15, twintig: 20, dertig: 30, thirty: 30, 'half': 0.5, anderhalf: 1.5, anderhalve: 1.5 };
{
  const nl = ['een', 'twee', 'drie', 'vier', 'vijf', 'zes', 'zeven', 'acht', 'negen'], en = ['one', 'two', 'three', 'four', 'five', 'six', 'seven', 'eight', 'nine'];
  ['elf', 'twaalf', 'dertien', 'veertien', 'vijftien', 'zestien', 'zeventien', 'achttien', 'negentien'].forEach((w, i) => { NUM[w] = 11 + i; }); ['six', 'seven', 'eight', 'nine', 'ten', 'eleven', 'twelve', 'thirteen', 'fourteen', 'fifteen', 'sixteen', 'seventeen', 'eighteen', 'nineteen'].forEach((w, i) => { NUM[w] = 6 + i; });
  Object.entries({ twintig: 20, dertig: 30, veertig: 40, vijftig: 50 }).forEach(([w, v]) => { NUM[w] = v; nl.forEach((u, i) => { NUM[u + (u.endsWith('e') ? 'ën' : 'en') + w] = v + i + 1; }); });
  Object.entries({ twenty: 20, thirty: 30, forty: 40, fifty: 50 }).forEach(([w, v]) => { NUM[w] = v; en.forEach((u, i) => { NUM[`${w} ${u}`] = NUM[`${w}-${u}`] = v + i + 1; }); });
}
const N = '(\\d+(?:[.,]\\d+)?|een half|half an|' + Object.keys(NUM).sort((a, b) => b.length - a.length).join('|') + ')';
const num = (s: string): number => (/^(een half|half an)$/i.test(s) ? 0.5 : NUM[s.toLowerCase()] ?? parseFloat(s.replace(',', '.')));
const DAYS: Record<string, number> = { zondag: 0, sunday: 0, maandag: 1, monday: 1, dinsdag: 2, tuesday: 2, woensdag: 3, wednesday: 3, donderdag: 4, thursday: 4, vrijdag: 5, friday: 5, zaterdag: 6, saturday: 6 };
const D = Object.keys(DAYS).join('|');
const MON = ['jan', 'feb', 'm(?:aa)?r', 'apr', 'me?i|may', 'jun', 'jul', 'aug', 'sep', 'o[kc]t', 'nov', 'dec'];
const UNIT = '(seconden?|sec|seconds?|minuten|minuut|min|minutes?|uur|uren|hours?|dag|dagen|days?|we(?:ek|ken|eks?))';
const mins = (u: string): number => (/^s/.test(u) ? 1 / 60 : /^m/.test(u) ? 1 : /^(u|h)/.test(u) ? 60 : /^d/.test(u) ? 1440 : 10080);

/** Finds a clock time: "8 uur", "8:30", "half negen", "kwart over 3", "3pm", "'s avonds om 8". */
function clock(t: string): { h: number; m: number; cut: string } | null {
  let m: RegExpExecArray | null, h = -1, mi = 0; const pm = /('s avonds|'s middags|vanavond|vanmiddag|\bavond\b|tonight|this evening|this afternoon)/i.test(t);
  const word = (s: string): number => (/^\d+$/.test(s) ? +s : { elf: 11, twaalf: 12 }[s.toLowerCase()] ?? NUM[s.toLowerCase()] ?? -1), W = '(\\d{1,2}|een|twee|drie|vier|vijf|zes|zeven|acht|negen|tien|elf|twaalf|one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve)';
  if ((m = /\b(?:om|at|rond)?\s*(\d{1,2})[:.](\d{2})(?:\s*uur|\s*(am|pm))?\b/i.exec(t))) { h = +m[1]; mi = +m[2]; if (/pm/i.test(m[3] ?? '') && h < 12) h += 12; }
  else if ((m = new RegExp(`\\b(?:at\\s+)?(half|quarter)\\s+(past|to)\\s+${W}\\b`, 'i').exec(t))) { const v = /to/i.test(m[2]); h = word(m[3]) - (v ? 1 : 0); mi = /half/i.test(m[1]) ? 30 : v ? 45 : 15; }
  else if ((m = new RegExp(`\\b(?:om\\s+)?${N}\\s+(?:minuten\\s+)?(over|voor)\\s+half\\s+${W}\\b`, 'i').exec(t))) { h = word(m[3]) - 1; mi = 30 + (/voor/i.test(m[2]) ? -1 : 1) * num(m[1]); }
  else if ((m = new RegExp(`\\b(?:om|rond|at|tegen)\\s+${N}\\s+(?:minuten\\s+|minutes\\s+)?(over|past|voor|to)\\s+${W}\\b`, 'i').exec(t))) { const v = /voor|to/i.test(m[2]); h = word(m[3]) - (v ? 1 : 0); mi = v ? 60 - num(m[1]) : num(m[1]); }
  else if ((m = new RegExp(`\\b(?:om\\s+)?${W}\\s+uur\\s+(?:en\\s+)?(\\d{1,2})\\b(?!\\s*(?:min|sec|uur))`, 'i').exec(t))) { h = word(m[1]); mi = +m[2]; }
  else if ((m = new RegExp(`\\b(?:om\\s+)?half\\s+${W}\\b`, 'i').exec(t))) { h = word(m[1]) - 1; mi = 30; }
  else if ((m = new RegExp(`\\b(?:om\\s+)?kwart\\s+(over|voor)\\s+${W}\\b`, 'i').exec(t))) { h = word(m[2]) - (/voor/i.test(m[1]) ? 1 : 0); mi = /voor/i.test(m[1]) ? 45 : 15; }
  else if ((m = /\b(?:at\s+)?(\d{1,2})\s*(am|pm)\b/i.exec(t))) { h = (+m[1] % 12) + (/pm/i.test(m[2]) ? 12 : 0); }
  else if ((m = new RegExp(`\\b(?:om|at)\\s+${W}(?:\\s+(?:uur|o'clock))?\\b`, 'i').exec(t)) || (m = new RegExp(`\\b${W}\\s+uur\\b`, 'i').exec(t))) h = word(m[1]);
  else if ((m = /\b(middernacht|midnight)\b/i.exec(t))) h = 0; else if ((m = /\b(12 uur 's middags|noon)\b/i.exec(t))) h = 12;
  if (!m || h < 0 || h > 24 || mi < 0 || mi > 59 || mi % 1) return null; if (pm && h < 12 && h > 0) h += 12;
  return { h: h % 24, m: mi, cut: m[0] };
}

/** Reads a Dutch or English time expression. Returns the schedule and the sentence without it. */
export function parseWhen(text: string, from = Date.now()): { when: When; rest: string } | null {
  let t = ` ${text.trim()} `; const cut = (s: string): void => { t = t.replace(s, ' '); }, end = (when: When) => ({ when, rest: t.replace(/(?<!\w)('s (ochtends|morgens|middags|avonds|nachts)|vanavond|vanmiddag|vanochtend|tonight)\b/gi, ' ').replace(/\s+/g, ' ').trim().replace(/^(om|dat|te|to|that|en|:|,)\s+/i, '') });
  let m: RegExpExecArray | null;
  if ((m = new RegExp(`\\b(?:elke|elk|iedere|ieder|every)\\s+(?:${N}\\s+)?(minuten|minuut|min|minutes?|uur|uren|hours?)\\b`, 'i').exec(t))) { cut(m[0]); const n = (m[1] ? num(m[1]) : 1) * mins(m[2].toLowerCase()); return n >= 1 ? end({ type: 'interval', minutes: Math.round(n) }) : null; }
  // The parts are added up: "over 1 uur en 30 minuten", "over een kwartier", "over 2 uur en een kwartier".
  const Q = '(?:een |drie |twee |a |three )?(?:kwartier|quarters?(?: of an hour)?)', part = `(?:${N}\\s+${UNIT}|${Q})`;
  if ((m = new RegExp(`\\b(?:over|in|na|after)\\s+${part}(?:\\s*(?:,|en|and)?\\s*${part})*\\b(?!\\s+(?:is|zijn))`, 'i').exec(t))) {
    let n = 0; const left = m[0].replace(new RegExp(Q, 'gi'), (x) => { n += 15 * (/drie|three/i.test(x) ? 3 : /twee/i.test(x) ? 2 : 1); return ' '; }); for (const p of left.matchAll(new RegExp(`${N}\\s+${UNIT}`, 'gi'))) n += num(p[1]) * mins(p[2].toLowerCase());
    cut(m[0]); return end({ type: 'at', ts: from + Math.round(n * 60_000) });
  }
  const rep = new RegExp(`\\b(?:elke|iedere|every|op)\\s+(werkdag(?:en)?|weekday|dag|day|ochtend|morgen|morning|middag|afternoon|avond|evening|nacht|night|maand|month|week|weekend|(?:${D})(?:en)?)\\b`, 'i').exec(t) ?? /\b(dagelijks|daily|wekelijks|weekly|maandelijks|monthly)\b/i.exec(t);
  const single = rep && /^op\s/i.test(rep[0]) && !/en$/i.test(rep[1]);
  if (rep && !single) {
    const k = rep[1].toLowerCase(); cut(rep[0]); const c = clock(t + (/avond|evening/.test(k) ? " 's avonds" : /middag|afternoon/.test(k) ? " 's middags" : '')); if (c) cut(c.cut);
    const h = c?.h ?? (/avond|evening/.test(k) ? 20 : /middag|afternoon/.test(k) ? 14 : /nacht|night/.test(k) ? 2 : 8), mi = c?.m ?? 0, day = DAYS[k.replace(/en$/, '')] ?? DAYS[k];
    return end({ type: 'cron', expr: `${mi} ${h} ${/maand(elijks)?$|month/.test(k) ? '1' : '*'} * ${/werkdag|weekday/.test(k) ? '1-5' : k === 'weekend' ? '0,6' : day !== undefined ? day : /^we(ek|kelijks)/.test(k) ? '1' : '*'}` });
  }
  const c = clock(t), d = new Date(from); let dated = false; if (c) cut(c.cut);
  if ((m = /\b(overmorgen|day after tomorrow)\b/i.exec(t))) { d.setDate(d.getDate() + 2); dated = true; cut(m[0]); }
  else if ((m = /\b(morgen(ochtend|middag|avond)?|tomorrow)\b/i.exec(t))) { d.setDate(d.getDate() + 1); dated = true; cut(m[0]); if (!c) { d.setHours(m[2] === 'avond' ? 20 : m[2] === 'middag' ? 14 : 9, 0, 0, 0); return end({ type: 'at', ts: d.getTime() }); } if (/avond|middag/.test(m[2] ?? '') && c.h < 12) c.h += 12; }
  else if ((m = /\b(vandaag|today)\b/i.exec(t))) { dated = true; cut(m[0]); }
  else if ((m = new RegExp(`\\b(?:(?:op|on|aanstaande|komende|next|volgende)\\s+)?(${D})\\b`, 'i').exec(t))) { d.setDate(d.getDate() + ((DAYS[m[1].toLowerCase()] - d.getDay() + 7) % 7 || 7)); dated = true; cut(m[0]); }
  else if ((m = new RegExp(`\\b(?:op\\s+)?(\\d{1,2})\\s+(${MON.map((x) => `(?:${x})`).join('|')})\\w*(?:\\s+(\\d{4}))?\\b`, 'i').exec(t))) { const mo = MON.findIndex((x) => new RegExp(`^(?:${x})`, 'i').test(m![2])); d.setFullYear(m[3] ? +m[3] : d.getFullYear(), mo, +m[1]); if (!m[3] && d.getTime() < from - 86400_000) d.setFullYear(d.getFullYear() + 1); dated = true; cut(m[0]); }
  if (!c && !dated) return null;
  if (!c && /vandaag|today/i.test(m?.[0] ?? '')) return null;
  d.setHours(c?.h ?? 9, c?.m ?? 0, 0, 0); if (!dated && d.getTime() <= from) { if (c && c.h < 12 && !/ochtend|morgen|morning/i.test(text) && d.getTime() + 12 * 3600_000 > from) d.setHours(c.h + 12); else d.setDate(d.getDate() + 1); }
  return d.getTime() > from ? end({ type: 'at', ts: d.getTime() }) : null;
}
const WD = ['zondag', 'maandag', 'dinsdag', 'woensdag', 'donderdag', 'vrijdag', 'zaterdag'];
export function describeWhen(w: When): string {
  if (w.type === 'interval') return w.minutes % 60 === 0 ? (w.minutes === 60 ? 'elk uur' : `elke ${w.minutes / 60} uur`) : w.minutes === 1 ? 'elke minuut' : `elke ${w.minutes} minuten`;
  if (w.type === 'at') { const d = new Date(w.ts), days = Math.round((new Date(d).setHours(0, 0, 0, 0) - new Date().setHours(0, 0, 0, 0)) / 86400_000), h = `${d.getHours()}:${String(d.getMinutes()).padStart(2, '0')}`; return days === 0 ? `vandaag om ${h}` : days === 1 ? `morgen om ${h}` : `${WD[d.getDay()]} ${d.toLocaleDateString('nl-NL', { day: 'numeric', month: 'long' })} om ${h}`; }
  const [mi, h, dom, mo, dow] = w.expr.split(/\s+/); if (!/^\d+$/.test(mi) || !/^\d+$/.test(h) || mo !== '*') return `schema ${w.expr}`;
  const at = `om ${h}:${mi.padStart(2, '0')}`; if (dom !== '*' && dow === '*') return `elke maand op dag ${dom} ${at}`; if (dow === '*') return `elke dag ${at}`; if (dow === '1-5') return `elke werkdag ${at}`; return `elke ${dow.split(',').map((x) => WD[+x % 7] ?? x).join(' en ')} ${at}`;
}
