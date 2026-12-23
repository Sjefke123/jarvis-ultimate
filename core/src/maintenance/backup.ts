import { createCipheriv, createDecipheriv, createHash, randomBytes, scryptSync } from 'node:crypto';
import { existsSync, mkdirSync, readFileSync, renameSync, rmSync, writeFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { gunzipSync, gzipSync } from 'node:zlib';

const MAGIC = Buffer.from('JARVISB1');
/** One encrypted file with the database (which contains only encrypted secrets) and the vault key, protected with the given key. */
export function pack(files: Record<string, Buffer>, secret: Buffer | string): Buffer {
  const names = Object.keys(files), head = Buffer.from(JSON.stringify({ v: 1, ts: Date.now(), files: names.map((n) => ({ n, size: files[n].length, sha256: createHash('sha256').update(files[n]).digest('hex') })) })), len = Buffer.alloc(4); len.writeUInt32BE(head.length);
  const salt = randomBytes(16), iv = randomBytes(12), c = createCipheriv('aes-256-gcm', key(secret, salt), iv); c.setAAD(MAGIC); const body = Buffer.concat([c.update(gzipSync(Buffer.concat([len, head, ...names.map((n) => files[n])]))), c.final()]); return Buffer.concat([MAGIC, Buffer.from([typeof secret === 'string' ? 1 : 0]), salt, iv, c.getAuthTag(), body]);
}
export function unpack(blob: Buffer, secret: Buffer | string): Record<string, Buffer> {
  if (!blob.subarray(0, 8).equals(MAGIC)) throw new Error('Dit is geen JARVIS-back-up.'); const salt = blob.subarray(9, 25), iv = blob.subarray(25, 37), tag = blob.subarray(37, 53); let raw: Buffer;
  try { const d = createDecipheriv('aes-256-gcm', key(secret, salt), iv); d.setAAD(MAGIC); d.setAuthTag(tag); raw = gunzipSync(Buffer.concat([d.update(blob.subarray(53)), d.final()])); } catch { throw new Error(blob[8] === 1 ? 'Het wachtwoord van deze back-up klopt niet, of het bestand is beschadigd.' : 'De sleutel past niet bij deze back-up, of het bestand is beschadigd.'); }
  const n = raw.readUInt32BE(0), head = JSON.parse(raw.subarray(4, 4 + n).toString('utf8')), out: Record<string, Buffer> = {}; let at = 4 + n; for (const f of head.files) { const b = raw.subarray(at, at + f.size); at += f.size; if (createHash('sha256').update(b).digest('hex') !== f.sha256) throw new Error(`${f.n} in de back-up is beschadigd.`); out[f.n] = b; } return out;
}
const key = (s: Buffer | string, salt: Buffer): Buffer => scryptSync(typeof s === 'string' ? s.normalize('NFKC') : s, salt, 32, { N: 32768, r: 8, p: 1, maxmem: 96 << 20 });
export const needsPassword = (blob: Buffer): boolean => blob[8] === 1;

/** Puts files back while JARVIS is stopped. The current data is kept next to it. */
export function restoreFiles(dataDir: string, files: Record<string, Buffer>): string {
  const keep = join(dataDir, `voor-herstel-${new Date().toISOString().slice(0, 19).replace(/[:T]/g, '-')}`); mkdirSync(keep, { recursive: true, mode: 0o700 });
  for (const n of ['jarvis.db', 'jarvis.db-wal', 'jarvis.db-shm', 'vault.key']) if (existsSync(join(dataDir, n)) && (files[n] || n.startsWith('jarvis.db-'))) renameSync(join(dataDir, n), join(keep, n));
  try { for (const [n, b] of Object.entries(files)) { if (!/^[\w.-]+$/.test(n)) throw new Error('Onverwacht bestand in back-up.'); const p = join(dataDir, n); mkdirSync(dirname(p), { recursive: true }); writeFileSync(p, b, { mode: 0o600 }); } } catch (e) { for (const n of ['jarvis.db', 'vault.key']) if (existsSync(join(keep, n))) { rmSync(join(dataDir, n), { force: true }); renameSync(join(keep, n), join(dataDir, n)); } throw e; }
  return keep;
}
void readFileSync;
