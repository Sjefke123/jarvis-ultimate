/** Safe calculator: numbers, + - * / ^ %, brackets and a few functions. Never evaluates code. */
export function calculate(input: string): number {
  const s = input.toLowerCase().replace(/(\d)\.(\d{3})(?=\D|$)(?!\.\d)/g, (m, a, b, i, all) => (/,\d/.test(all) ? a + b : m)).replace(/(\d),(\d)/g, '$1.$2').replace(/\bkeer\b|×|\bmaal\b|\btimes\b|(?<=\d)\s*x\s*(?=\d)/g, '*').replace(/\bgedeeld door\b|\bdivided by\b|÷|:/g, '/').replace(/\bplus\b/g, '+').replace(/\bmin\b|\bminus\b|−/g, '-').replace(/\btot de macht\b|\bto the power of\b|\*\*/g, '^').replace(/(\d+(?:\.\d+)?)\s*(?:%|procent|percent)\s*(?:van|of)\s*/g, '($1/100)*').replace(/\b(wortel|sqrt|square root)( van| of)?\b/g, 'sqrt').replace(/€|\$/g, '');
  const tok = s.match(/\d+(?:\.\d+)?|[a-z]+|[-+*/^%()]/g) ?? []; let i = 0; if (tok.join('').length !== s.replace(/\s+/g, '').length || !tok.length) throw new Error('Dit is geen berekening die ik begrijp.');
  const FN: Record<string, (x: number) => number> = { sqrt: Math.sqrt, sin: Math.sin, cos: Math.cos, tan: Math.tan, ln: Math.log, log: Math.log10, abs: Math.abs, round: Math.round };
  const atom = (): number => { const t = tok[i++]; if (t === '-') return -pow(); if (t === '+') return pow(); if (t === '(') { const v = sum(); if (tok[i++] !== ')') throw new Error('Er mist een haakje.'); return v; } if (t === 'pi') return Math.PI; if (t in FN) return FN[t](atom()); if (t === undefined || !/^\d/.test(t)) throw new Error('Dit is geen berekening die ik begrijp.'); return +t; };
  const post = (): number => { let v = atom(); while (tok[i] === '%' && !(tok[i + 1] && /[\d(]/.test(tok[i + 1]))) { i++; v /= 100; } return v; };
  const pow = (): number => { const b = post(); if (tok[i] === '^') { i++; return b ** pow(); } return b; };
  const mul = (): number => { let v = pow(); while (tok[i] === '*' || tok[i] === '/' || tok[i] === '%') { const o = tok[i++], r = pow(); if (o !== '*' && r === 0) throw new Error('Delen door nul kan niet.'); v = o === '*' ? v * r : o === '/' ? v / r : v % r; } return v; };
  const sum = (): number => { let v = mul(); while (tok[i] === '+' || tok[i] === '-') v = tok[i++] === '+' ? v + mul() : v - mul(); return v; };
  const v = sum(); if (i !== tok.length || !Number.isFinite(v)) throw new Error('Dit is geen berekening die ik begrijp.'); return Math.round(v * 1e10) / 1e10;
}
