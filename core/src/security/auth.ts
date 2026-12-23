import { randomInt, scryptSync, timingSafeEqual, randomBytes } from 'node:crypto';
import type { Db } from '../lib/db.ts';
import type { Audit } from './audit.ts';
import { RateLimiter } from './ratelimit.ts';
import { HttpError } from '../lib/http.ts';
import { id, sha256, token } from '../lib/util.ts';

export interface Session { id: string; device_name: string; platform: string; ip: string; created_at: number; last_seen: number; expires_at: number; local?: boolean }
const DAY = 86400_000;

export class Auth {
  private db: Db; private audit: Audit;
  private attempts = new RateLimiter(6, 6 / 300);
  private pairAttempts = new RateLimiter(8, 8 / 600);
  private pairs = new Map<string, { expires: number; by: string }>();
  /** Token of the desktop shell that started this core; only accepted from this computer. */
  private localToken = process.env.JARVIS_LOCAL_TOKEN || '';
  /** Needed for first-time setup from another machine; shown by the installer. */
  readonly setupCode: string;

  constructor(db: Db, audit: Audit) {
    this.db = db; this.audit = audit;
    this.setupCode = process.env.JARVIS_SETUP_CODE || String(randomInt(10_000_000, 99_999_999));
  }

  hasOwner(): boolean { return !!this.db.get('SELECT 1 FROM owner'); }
  ownerName(): string { return this.db.get<{ name: string }>('SELECT name FROM owner')?.name ?? ''; }

  private hashPassword(pw: string, salt = randomBytes(16)): string { return `scrypt$${salt.toString('base64')}$${scryptSync(pw.normalize('NFKC'), salt, 32, { N: 32768, r: 8, p: 1, maxmem: 96 << 20 }).toString('base64')}`; }
  private checkPassword(pw: string, stored: string): boolean {
    const [, salt, hash] = stored.split('$');
    return timingSafeEqual(Buffer.from(this.hashPassword(pw, Buffer.from(salt, 'base64')).split('$')[2], 'base64'), Buffer.from(hash, 'base64'));
  }
  private requireStrong(pw: unknown): asserts pw is string {
    if (typeof pw !== 'string' || pw.length < 8) throw new HttpError(400, 'Kies een wachtwoord van minstens 8 tekens.', 'weak_password');
    if (/^(.)\1+$/.test(pw) || ['password', 'wachtwoord', '12345678', 'jarvis123', 'welkom01'].includes(pw.toLowerCase())) throw new HttpError(400, 'Dit wachtwoord is te makkelijk te raden.', 'weak_password');
  }

  setup(input: { password: unknown; name?: string; code?: string }, meta: { ip: string; loopback: boolean; device?: string; platform?: string }) {
    if (this.hasOwner()) throw new HttpError(409, 'JARVIS is al ingesteld. Log in met je wachtwoord.', 'already_setup');
    if (!meta.loopback) {
      const wait = this.attempts.take('setup:' + meta.ip);
      if (wait) throw new HttpError(429, `Te veel pogingen. Wacht ${wait} s.`, 'rate_limited');
      if (String(input.code ?? '') !== this.setupCode) throw new HttpError(403, 'Vul de instelcode in die de installatie op de server liet zien.', 'setup_code');
    }
    this.requireStrong(input.password);
    this.db.run('INSERT INTO owner(id,name,pass_hash,created_at) VALUES(1,?,?,?)', String(input.name ?? '').slice(0, 60), this.hashPassword(input.password), Date.now());
    this.audit.add('user', 'auth.setup', meta.device ?? '', 'ok');
    return this.createSession(meta.device ?? 'Browser', meta.platform ?? 'web', meta.ip);
  }

  login(password: unknown, meta: { ip: string; device?: string; platform?: string }) {
    const wait = this.attempts.take(meta.ip);
    if (wait) { this.audit.add('anon', 'auth.login', meta.ip, 'geblokkeerd'); throw new HttpError(429, `Te veel pogingen. Wacht ${wait} s.`, 'rate_limited'); }
    const o = this.db.get<{ pass_hash: string }>('SELECT pass_hash FROM owner');
    if (!o || typeof password !== 'string' || !this.checkPassword(password, o.pass_hash)) {
      this.audit.add('anon', 'auth.login', meta.ip, 'geweigerd');
      throw new HttpError(401, 'Onjuist wachtwoord.', 'bad_credentials');
    }
    this.attempts.reset(meta.ip);
    this.audit.add('user', 'auth.login', meta.device ?? meta.ip, 'ok');
    return this.createSession(meta.device ?? 'Browser', meta.platform ?? 'web', meta.ip);
  }

  changePassword(old: unknown, next: unknown, keepSession: string): void {
    const o = this.db.get<{ pass_hash: string }>('SELECT pass_hash FROM owner');
    if (o && (typeof old !== 'string' || !this.checkPassword(old, o.pass_hash))) throw new HttpError(401, 'Het huidige wachtwoord klopt niet.', 'bad_credentials');
    this.requireStrong(next);
    if (o) this.db.run('UPDATE owner SET pass_hash=?', this.hashPassword(next));
    else this.db.run('INSERT INTO owner(id,name,pass_hash,created_at) VALUES(1,?,?,?)', '', this.hashPassword(next), Date.now());
    this.db.run('UPDATE sessions SET revoked=1 WHERE id<>?', keepSession);
    this.audit.add('user', 'auth.password', '', 'ok', 'andere sessies uitgelogd');
  }
  /** Used by the recovery command on the machine itself. */
  resetPassword(next: string): void {
    this.requireStrong(next);
    this.db.run('DELETE FROM owner'); this.db.run('UPDATE sessions SET revoked=1');
    this.db.run('INSERT INTO owner(id,name,pass_hash,created_at) VALUES(1,?,?,?)', '', this.hashPassword(next), Date.now());
    this.audit.add('console', 'auth.reset', '', 'ok');
  }

  private createSession(device: string, platform: string, ip: string): { token: string; session: Session } {
    const t = token(), sid = id('ses'), ts = Date.now(), ttl = platform === 'web' ? 30 * DAY : 365 * DAY;
    this.db.run('INSERT INTO sessions(id,token_hash,device_name,platform,ip,created_at,last_seen,expires_at) VALUES(?,?,?,?,?,?,?,?)', sid, sha256(t), device.slice(0, 80), platform.slice(0, 30), ip, ts, ts, ts + ttl);
    return { token: t, session: { id: sid, device_name: device, platform, ip, created_at: ts, last_seen: ts, expires_at: ts + ttl } };
  }

  /** Returns the session for a token, or null. */
  verify(t: string | undefined, ip: string, loopback: boolean): Session | null {
    if (!t) return null;
    if (this.localToken && loopback && t.length === this.localToken.length && timingSafeEqual(Buffer.from(t), Buffer.from(this.localToken))) {
      return { id: 'local', device_name: 'Deze computer', platform: 'desktop', ip, created_at: 0, last_seen: Date.now(), expires_at: 0, local: true };
    }
    const s = this.db.get<Session & { revoked: number }>('SELECT * FROM sessions WHERE token_hash=?', sha256(t));
    const ts = Date.now();
    if (!s || s.revoked || s.expires_at < ts) return null;
    if (ts - s.last_seen > 60_000) this.db.run('UPDATE sessions SET last_seen=?, ip=?, expires_at=max(expires_at, ?) WHERE id=?', ts, ip, ts + (s.platform === 'web' ? 14 : 180) * DAY, s.id);
    return s;
  }

  sessions(): Session[] { return this.db.all<Session>('SELECT id,device_name,platform,ip,created_at,last_seen,expires_at FROM sessions WHERE revoked=0 AND expires_at>? ORDER BY last_seen DESC', Date.now()); }
  revoke(sessionId: string): void { this.db.run('UPDATE sessions SET revoked=1 WHERE id=?', sessionId); this.audit.add('user', 'auth.revoke', sessionId); }

  startPairing(by: string): { code: string; expires: number } {
    const code = String(randomInt(0, 100_000_000)).padStart(8, '0'), expires = Date.now() + 10 * 60_000;
    for (const [c, p] of this.pairs) if (p.expires < Date.now()) this.pairs.delete(c);
    this.pairs.set(sha256(code), { expires, by });
    this.audit.add('user', 'auth.pair.start', by);
    return { code, expires };
  }
  finishPairing(code: unknown, meta: { ip: string; device: string; platform: string }) {
    const wait = this.pairAttempts.take(meta.ip);
    if (wait) throw new HttpError(429, `Te veel pogingen. Wacht ${wait} s.`, 'rate_limited');
    const key = sha256(String(code ?? '').replace(/\D/g, '')), p = this.pairs.get(key);
    if (!p || p.expires < Date.now()) { this.audit.add('anon', 'auth.pair', meta.ip, 'geweigerd'); throw new HttpError(403, 'De koppelcode klopt niet of is verlopen. Maak een nieuwe code.', 'bad_code'); }
    this.pairs.delete(key);
    this.audit.add('user', 'auth.pair', `${meta.device} (${meta.platform})`, 'ok');
    return this.createSession(meta.device || 'Apparaat', meta.platform || 'device', meta.ip);
  }
}
