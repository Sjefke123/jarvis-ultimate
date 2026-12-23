import { norm } from '../lib/util.ts';

/** Words that carry no meaning for searching. */
export const STOP = new Set(('de het een en of maar want dus als dan dat die dit deze is zijn was waren ben bent wordt worden heeft heb hebben had kan kun kunnen kon zal zou zullen moet moeten mag mijn jouw jij je ik hij zij ze we wij jullie hun ons onze u uw me mij hem haar er hier daar niet geen wel ook nog al te van voor met aan in op uit bij naar om door over tot tegen onder tussen wat wie waar wanneer hoe waarom welke welk graag even eens toch heel erg meer minder ' +
  'the a an and or but so if then that this these those is are was were be been has have had can could will would shall should must may my your i you he she we they it its me him her them us our not no yes too also still of for with at in on from to by about into over under between what who where when how why which please just very more less do does did').split(' '));

export const words = (s: string): string[] => norm(s).split(' ').filter((w) => w.length > 1 && !STOP.has(w));
/** Light stemming that is safe for both Dutch and English. */
export const stem = (w: string): string => (w.length > 5 ? w.replace(/(heden|ingen|ing|elijk|eren|en|es|ed|er|e|s)$/, '') : w.length > 4 ? w.replace(/(en|s|e)$/, '') : w);

export const DIM = 384;
function h32(s: string): number { let h = 2166136261; for (let i = 0; i < s.length; i++) { h ^= s.charCodeAt(i); h = Math.imul(h, 16777619); } return h >>> 0; }

/** Text vector from hashed words and letter groups. Works offline and without a model; matches spelling and word forms, not true meaning. */
export function hashVec(text: string): Float32Array {
  const v = new Float32Array(DIM);
  const add = (k: string, w: number) => { const h = h32(k); v[h % DIM] += (h >>> 16) & 1 ? w : -w; };
  for (const w of words(text)) {
    add('w:' + stem(w), 1);
    const p = `^${w}$`;
    for (let i = 0; i + 3 <= p.length; i++) add('g:' + p.slice(i, i + 3), 0.3);
  }
  return unit(v);
}
export function unit(v: Float32Array | number[]): Float32Array {
  const f = v instanceof Float32Array ? v : Float32Array.from(v);
  let n = 0; for (const x of f) n += x * x;
  if (n > 0) { n = Math.sqrt(n); for (let i = 0; i < f.length; i++) f[i] /= n; }
  return f;
}
export function cosine(a: Float32Array, b: Float32Array): number { if (a.length !== b.length) return 0; let s = 0; for (let i = 0; i < a.length; i++) s += a[i] * b[i]; return s; }
export const toBlob = (v: Float32Array): Uint8Array => new Uint8Array(v.buffer.slice(v.byteOffset, v.byteOffset + v.byteLength));
export const fromBlob = (b: Uint8Array): Float32Array => new Float32Array(b.buffer.slice(b.byteOffset, b.byteOffset + b.byteLength));
