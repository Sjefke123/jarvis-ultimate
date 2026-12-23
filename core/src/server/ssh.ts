import { createHash } from 'node:crypto';
import ssh2, { type Client as ClientT, type ConnectConfig } from 'ssh2';
import type { ExecOut } from '../tools/computer.ts';
import { HttpError } from '../lib/http.ts';

const { Client, utils } = ssh2;
export interface SshTarget { host: string; port: number; user: string; password?: string; privateKey?: string; passphrase?: string; hostKey: string | null }
export const keyPrint = (key: Buffer): string => 'SHA256:' + createHash('sha256').update(key).digest('base64').replace(/=+$/, '');

export function friendlySsh(e: any): Error {
  const m = String(e?.message ?? e);
  if (e instanceof HttpError) return e;
  if (/All configured authentication/i.test(m)) return new HttpError(401, 'De server weigert de aanmelding. Controleer gebruikersnaam en sleutel of wachtwoord.', 'ssh_auth');
  if (/ECONNREFUSED/.test(m)) return new HttpError(502, 'De server is bereikbaar, maar SSH antwoordt niet op deze poort.', 'ssh_refused');
  if (/ENOTFOUND|EAI_AGAIN/.test(m)) return new HttpError(502, 'Deze servernaam bestaat niet of is nu niet te vinden.', 'ssh_dns');
  if (/ETIMEDOUT|EHOSTUNREACH|ENETUNREACH|Timed out/i.test(m)) return new HttpError(504, 'De server antwoordt niet. Staat hij aan en is het netwerk (bijvoorbeeld Tailscale) verbonden?', 'ssh_timeout');
  if (/Cannot parse privateKey|Encrypted.*no passphrase|bad decrypt|Bad passphrase/i.test(m)) return new HttpError(400, 'De privésleutel is ongeldig of heeft een (ander) wachtwoord nodig.', 'ssh_key');
  return new HttpError(502, `SSH-fout: ${m}`, 'ssh');
}

/** Opens a connection only to look at the host key, so the user can compare the fingerprint before trusting it. */
export function probeHostKey(host: string, port: number): Promise<string> {
  return new Promise((ok, fail) => {
    const c = new Client(); let print = ''; const t = setTimeout(() => { c.destroy(); fail(friendlySsh('Timed out')); }, 12_000);
    c.on('error', (e) => { clearTimeout(t); if (print) ok(print); else fail(friendlySsh(e)); });
    c.on('close', () => { clearTimeout(t); if (print) ok(print); });
    c.connect({ host, port, username: 'jarvis-probe', readyTimeout: 10_000, hostVerifier: (key: Buffer) => { print = keyPrint(key); return false; } });
  });
}
export function newKeyPair(comment: string): { privateKey: string; publicKey: string } { const k = utils.generateKeyPairSync('ed25519', { comment }); return { privateKey: k.private, publicKey: k.public }; }
export function publicOf(privateKey: string, passphrase?: string): string { const k: any = utils.parseKey(privateKey, passphrase); if (k instanceof Error || !k) throw friendlySsh('Cannot parse privateKey'); const one = Array.isArray(k) ? k[0] : k; return `${one.type} ${one.getPublicSSH().toString('base64')}`; }

/** One reused connection per server; closed after a few minutes without work. */
export class SshPool {
  private live = new Map<string, { c: ClientT; last: number; users: number }>(); private opening = new Map<string, Promise<ClientT>>(); private timer: NodeJS.Timeout;
  constructor() { this.timer = setInterval(() => { for (const [k, v] of this.live) if (!v.users && Date.now() - v.last > 240_000) { v.c.end(); this.live.delete(k); } }, 30_000); this.timer.unref(); }

  private connect(key: string, t: SshTarget): Promise<ClientT> {
    const cur = this.live.get(key); if (cur) return Promise.resolve(cur.c);
    let p = this.opening.get(key);
    if (!p) {
      p = new Promise<ClientT>((ok, fail) => {
        const c = new Client(); let mismatch = '';
        const cfg: ConnectConfig = { host: t.host, port: t.port, username: t.user, readyTimeout: 15_000, keepaliveInterval: 20_000, keepaliveCountMax: 3, password: t.password || undefined, privateKey: t.privateKey || undefined, passphrase: t.passphrase || undefined, tryKeyboard: !!t.password,
          hostVerifier: (k: Buffer) => { const fp = keyPrint(k); if (!t.hostKey) { mismatch = 'De vingerafdruk van deze server is nog niet bevestigd.'; return false; } if (fp !== t.hostKey) { mismatch = `LET OP: de vingerafdruk van deze server is veranderd (nu ${fp}). JARVIS verbindt niet. Heb je de server opnieuw geïnstalleerd, bevestig dan de nieuwe vingerafdruk bij Servers.`; return false; } return true; } };
        c.on('keyboard-interactive', (_n, _i, _l, prompts, finish) => finish(prompts.map(() => t.password ?? '')));
        c.on('ready', () => { this.live.set(key, { c, last: Date.now(), users: 0 }); ok(c); });
        c.on('error', (e) => { this.live.delete(key); fail(mismatch ? new HttpError(495, mismatch, 'ssh_hostkey') : friendlySsh(e)); });
        c.on('close', () => { this.live.delete(key); fail(mismatch ? new HttpError(495, mismatch, 'ssh_hostkey') : friendlySsh('Verbinding gesloten')); });
        try { c.connect(cfg); } catch (e) { fail(friendlySsh(e)); }
      }).finally(() => this.opening.delete(key));
      this.opening.set(key, p);
    }
    return p;
  }
  async exec(key: string, t: SshTarget, cmd: string, o: { timeoutMs?: number; input?: string; signal?: AbortSignal; maxChars?: number; onData?: (s: string) => void } = {}): Promise<ExecOut> {
    const c = await this.connect(key, t), slot = this.live.get(key), t0 = Date.now(), max = o.maxChars ?? 400_000; if (slot) slot.users++;
    try {
      return await new Promise<ExecOut>((ok, fail) => {
        c.exec(cmd, (err, ch) => {
          if (err) { this.drop(key); fail(friendlySsh(err)); return; }
          let stdout = '', stderr = '', code: number | null = null, timedOut = false;
          const stop = () => { try { ch.signal('TERM'); } catch { /* closed */ } ch.close(); }, timer = setTimeout(() => { timedOut = true; stop(); }, o.timeoutMs ?? 60_000);
          o.signal?.addEventListener('abort', stop, { once: true });
          ch.on('data', (d: Buffer) => { const s = d.toString(); if (stdout.length < max) stdout += s; o.onData?.(s); }); ch.stderr.on('data', (d: Buffer) => { const s = d.toString(); if (stderr.length < max) stderr += s; o.onData?.(s); });
          ch.on('exit', (x: number | null) => { code = x; }); ch.on('close', () => { clearTimeout(timer); o.signal?.removeEventListener('abort', stop); ok({ code, stdout, stderr, ms: Date.now() - t0, timedOut }); });
          if (o.input !== undefined) ch.write(o.input); ch.end();
        });
      });
    } finally { if (slot) { slot.users--; slot.last = Date.now(); } }
  }
  drop(key: string): void { this.live.get(key)?.c.destroy(); this.live.delete(key); }
  close(): void { clearInterval(this.timer); for (const k of [...this.live.keys()]) this.drop(k); }
}
