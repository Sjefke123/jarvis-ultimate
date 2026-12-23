import { createCipheriv, createDecipheriv, createHash, randomBytes } from 'node:crypto';
import { chmodSync, existsSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { dirname } from 'node:path';
import type { Db } from '../lib/db.ts';

/**
 * Encrypted storage for API keys, SSH passwords and private keys (AES-256-GCM).
 * The master key comes from JARVIS_MASTER_KEY (the desktop app keeps it in the operating system's key store) or from
 * a file that only the owner of the process can read. Values never leave the core through the API.
 */
export class Vault {
  private key: Buffer;
  private db: Db;
  readonly keySource: 'env' | 'file';

  constructor(db: Db, keyFile: string, envKey = process.env.JARVIS_MASTER_KEY) {
    this.db = db;
    // A key file wins: it is only there when no system key store is used or after restoring a backup.
    if (envKey && !existsSync(keyFile)) {
      const raw = Buffer.from(envKey, 'base64');
      this.key = raw.length === 32 ? raw : createHash('sha256').update(envKey).digest();
      this.keySource = 'env';
    } else {
      this.keySource = 'file';
      if (!existsSync(keyFile)) {
        const hasSecrets = !!db.get('SELECT 1 FROM secrets LIMIT 1');
        if (hasSecrets) throw new Error(`De kluissleutel ${keyFile} ontbreekt terwijl er versleutelde gegevens zijn. Zet de sleutel terug uit een back-up.`);
        mkdirSync(dirname(keyFile), { recursive: true });
        writeFileSync(keyFile, randomBytes(32).toString('base64'), { mode: 0o600 });
      }
      try { chmodSync(keyFile, 0o600); } catch { /* Windows uses ACLs of the user profile */ }
      this.key = Buffer.from(readFileSync(keyFile, 'utf8').trim(), 'base64');
      if (this.key.length !== 32) throw new Error(`De kluissleutel ${keyFile} is beschadigd.`);
    }
  }

  encrypt(plain: string, aad: string): string {
    const iv = randomBytes(12), c = createCipheriv('aes-256-gcm', this.key, iv);
    c.setAAD(Buffer.from(aad));
    const ct = Buffer.concat([c.update(plain, 'utf8'), c.final()]);
    return 'v1.' + Buffer.concat([iv, c.getAuthTag(), ct]).toString('base64');
  }
  decrypt(blob: string, aad: string): string {
    if (!blob.startsWith('v1.')) throw new Error('Onbekend kluisformaat');
    const b = Buffer.from(blob.slice(3), 'base64');
    const d = createDecipheriv('aes-256-gcm', this.key, b.subarray(0, 12));
    d.setAAD(Buffer.from(aad)); d.setAuthTag(b.subarray(12, 28));
    return Buffer.concat([d.update(b.subarray(28)), d.final()]).toString('utf8');
  }

  set(name: string, value: string, note = ''): void {
    this.db.run('INSERT INTO secrets(name,value,note,updated_at) VALUES(?,?,?,?) ON CONFLICT(name) DO UPDATE SET value=excluded.value, note=excluded.note, updated_at=excluded.updated_at',
      name, this.encrypt(value, name), note, Date.now());
  }
  get(name: string): string | null {
    const r = this.db.get<{ value: string }>('SELECT value FROM secrets WHERE name=?', name);
    return r ? this.decrypt(r.value, name) : null;
  }
  has(name: string): boolean { return !!this.db.get('SELECT 1 FROM secrets WHERE name=?', name); }
  delete(name: string): void { this.db.run('DELETE FROM secrets WHERE name=?', name); }
  /** Raw key, only for backups that are encrypted themselves. */
  exportKey(): Buffer { return Buffer.from(this.key); }
  /** Names and dates only. */
  list(): { name: string; note: string; updated_at: number }[] { return this.db.all('SELECT name, note, updated_at FROM secrets ORDER BY name'); }

  /** Proves that stored values can still be read with the current key. */
  verify(): { ok: boolean; broken: string[] } {
    const broken = this.db.all<{ name: string; value: string }>('SELECT name,value FROM secrets').filter((r) => { try { this.decrypt(r.value, r.name); return false; } catch { return true; } }).map((r) => r.name);
    return { ok: !broken.length, broken };
  }
}
