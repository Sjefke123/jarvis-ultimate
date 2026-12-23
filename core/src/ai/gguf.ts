import { closeSync, openSync, readSync, statSync } from 'node:fs';

export interface GgufInfo { arch: string; name: string; sizeLabel: string; params?: number; ctx?: number; layers?: number; quant: string; embedding: boolean; projector: boolean; sizeBytes: number; experts?: number; expertsUsed?: number }

const QUANT: Record<number, string> = { 0: 'F32', 1: 'F16', 2: 'Q4_0', 7: 'Q8_0', 8: 'Q5_0', 10: 'Q2_K', 11: 'Q3_K_S', 12: 'Q3_K_M', 13: 'Q3_K_L', 14: 'Q4_K_S', 15: 'Q4_K_M', 16: 'Q5_K_S', 17: 'Q5_K_M', 18: 'Q6_K', 30: 'IQ4_XS', 32: 'BF16' };
const SIZES: Record<number, number> = { 0: 1, 1: 1, 2: 2, 3: 2, 4: 4, 5: 4, 6: 4, 7: 1, 10: 8, 11: 8, 12: 8 };

/** Reads only the header of a GGUF file. Throws when the file is not a (complete) GGUF header. */
export function readGguf(path: string): GgufInfo {
  const fd = openSync(path, 'r'), size = statSync(path).size;
  let buf = Buffer.alloc(0), base = 0, pos = 0;
  const need = (n: number): number => {
    if (pos + n > base + buf.length || pos < base) {
      const want = Math.max(n, 1 << 20), b = Buffer.alloc(want), got = readSync(fd, b, 0, want, pos);
      if (got < n) throw new Error('Onvolledig GGUF-bestand');
      buf = b.subarray(0, got); base = pos;
    }
    const at = pos - base; pos += n; return at;
  };
  const u32 = () => { const i = need(4); return buf.readUInt32LE(i); };
  const u64 = () => { const i = need(8); return Number(buf.readBigUInt64LE(i)); };
  const str = () => { const n = u64(); if (n > 50_000_000) throw new Error('Beschadigd GGUF-bestand'); const i = need(n); return buf.toString('utf8', i, i + n); };
  const value = (t: number): any => {
    if (t === 8) return str();
    if (t === 9) {
      const et = u32(), n = u64();
      if (et === 8) for (let i = 0; i < n; i++) { const l = u64(); pos += l; } else pos += n * (SIZES[et] ?? 0);
      return undefined;
    }
    const w = SIZES[t]; if (!w) throw new Error(`Onbekend GGUF-type ${t}`);
    const i = need(w);
    switch (t) { case 0: return buf.readUInt8(i); case 1: return buf.readInt8(i); case 2: return buf.readUInt16LE(i); case 3: return buf.readInt16LE(i); case 4: return buf.readUInt32LE(i); case 5: return buf.readInt32LE(i); case 6: return buf.readFloatLE(i); case 7: return buf.readUInt8(i) === 1; case 10: return Number(buf.readBigUInt64LE(i)); case 11: return Number(buf.readBigInt64LE(i)); default: return buf.readDoubleLE(i); }
  };
  try {
    const m = need(4);
    if (buf.toString('latin1', m, m + 4) !== 'GGUF') throw new Error('Geen GGUF-bestand');
    const version = u32();
    if (version < 2) throw new Error(`GGUF-versie ${version} is te oud`);
    u64();
    const n = u64(), kv: Record<string, any> = {};
    for (let i = 0; i < n; i++) {
      const k = str();
      // The tokenizer lists are megabytes long and come after everything needed here.
      if (k === 'tokenizer.ggml.tokens' && kv['general.architecture']) break;
      const v = value(u32());
      if (v !== undefined) kv[k] = v;
    }
    const arch = String(kv['general.architecture'] ?? 'onbekend'), label = String(kv['general.size_label'] ?? '');
    const pm = /^(?:(\d+)x)?([\d.]+)([KMBT])/i.exec(label);
    const params = kv['general.parameter_count'] ? kv['general.parameter_count'] / 1e9 : pm ? (pm[1] ? +pm[1] : 1) * +pm[2] * ({ K: 1e-6, M: 1e-3, B: 1, T: 1000 } as any)[pm[3].toUpperCase()] : undefined;
    return {
      arch, name: String(kv['general.name'] ?? ''), sizeLabel: label, params, ctx: kv[`${arch}.context_length`], layers: kv[`${arch}.block_count`], quant: QUANT[kv['general.file_type']] ?? '',
      embedding: !!kv[`${arch}.pooling_type`] || /embed|bert/i.test(arch + String(kv['general.name'] ?? '')), projector: arch === 'clip' || kv['general.type'] === 'mmproj', sizeBytes: size, experts: kv[`${arch}.expert_count`], expertsUsed: kv[`${arch}.expert_used_count`],
    };
  } finally { closeSync(fd); }
}
