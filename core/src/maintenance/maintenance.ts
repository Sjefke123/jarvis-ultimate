import { createHash } from 'node:crypto';
import { cpSync, existsSync, mkdirSync, mkdtempSync, readFileSync, readdirSync, realpathSync, renameSync, rmSync, statSync, symlinkSync, unlinkSync, writeFileSync } from 'node:fs';
import { basename, dirname, join } from 'node:path';
import os from 'node:os';
import type { Core } from '../core.ts';
import { REPO, VERSION } from '../config.ts';
import { HttpError } from '../lib/http.ts';
import { cmpVersion, errMsg, fmtBytes, id, sha256, withTimeout } from '../lib/util.ts';
import { exec, WIN } from '../tools/computer.ts';
import { pack, unpack } from './backup.ts';

export interface HealthItem { id: string; name: string; ok: boolean; level: 'goed' | 'let op' | 'fout'; text: string; ms: number; fix?: string }
export const RESTART = 75;
/** Folder that holds `versions/<v>` and `current` for a managed installation, or null when running from source or desktop app. */
export function appRoot(from = process.argv[1] ?? ''): string | null { let p = from; try { p = realpathSync(from); } catch { /* bundled */ } const m = /^(.*)[\\/]versions[\\/][^\\/]+[\\/]/.exec(p); return m && existsSync(join(m[1], 'versions')) ? m[1] : null; }
export function currentVersion(root: string): string | null { try { return readFileSync(join(root, 'current.txt'), 'utf8').trim() || null; } catch { return null; } }
/** Switches the active version in one step: text file first (used by the launcher), symlink for convenience. */
export function activate(root: string, v: string): void { const tmp = join(root, 'current.tmp'); writeFileSync(tmp, v + '\n'); renameSync(tmp, join(root, 'current.txt')); if (!WIN) { const l = join(root, 'current'), n = join(root, 'current.new'); try { rmSync(n, { force: true }); symlinkSync(join('versions', v), n); renameSync(n, l); } catch { /* the text file is leading */ } } }

export class Maintenance {
  private k: Core; private timers: NodeJS.Timeout[] = []; last: { ts: number; items: HealthItem[] } | null = null; update: any = null;
  constructor(k: Core) { this.k = k;
    k.tools.add({ name: 'jarvis_maintain', group: 'system', nl: 'Onderhoud van JARVIS zelf', en: 'Maintain JARVIS', desc: 'Controleer JARVIS zelf, maak een back-up of kijk of er een nieuwe versie is.', params: { action: { type: 'string', enum: ['controle', 'back-up', 'updatecontrole'], description: 'Wat' } }, required: ['action'], need: 'system.info', say: (a) => `JARVIS: ${a.action}`, timeoutMs: 600_000, run: async (a) => (a.action === 'controle' ? this.health() : a.action === 'back-up' ? this.backup('handmatig') : this.checkUpdate()) });
  }
  private get dir(): string { return join(this.k.dataDir, 'backups'); }
  start(): void {
    const s = () => this.k.settings.all.maintenance; let lastHealth = Date.now();
    const t = setInterval(() => { const h = new Date().getHours(), day = new Date().toISOString().slice(0, 10); if (s().autoBackup && h === s().backupHour && this.k.settings.state('lastBackupDay', '') !== day) { this.k.settings.setState('lastBackupDay', day); this.backup('automatisch').catch((e) => this.k.notify('Back-up mislukt', errMsg(e), 'error')); this.housekeeping(); } if (Date.now() - lastHealth > s().healthMinutes * 60_000) { lastHealth = Date.now(); void this.health().then((r) => { for (const i of r.items) if (i.level === 'fout') this.k.bus.emit('maintenance.issue', { title: i.name, detail: i.text }); }); } if (s().updateCheck && Date.now() - this.k.settings.state('lastUpdateCheck', 0) > 86400_000) { this.k.settings.setState('lastUpdateCheck', Date.now()); void this.checkUpdate().then((u) => { if (u.available) this.k.notify(`JARVIS ${u.version} is beschikbaar`, 'Bekijk de wijzigingen en installeer bij Beveiliging en onderhoud.', 'info'); }).catch(() => undefined); } }, 60_000); t.unref(); this.timers.push(t);
  }
  stop(): void { for (const t of this.timers) clearInterval(t); this.timers = []; }
  housekeeping(): void { this.k.memory.maintain(); this.k.tasks.prune(); this.k.servers.prune(); this.k.files.emptyTrash(30); const old = Date.now() - 90 * 86400_000; for (const [t, c] of [['ai_calls', 'ts'], ['notifications', 'ts'], ['automation_runs', 'ts'], ['evaluations', 'ts'], ['ai_cache', 'created_at']]) this.k.db.run(`DELETE FROM ${t} WHERE ${c}<?`, old); }

  // ---- health --------------------------------------------------------------------------------------------------------------
  async health(): Promise<{ ok: boolean; items: HealthItem[] }> {
    const k = this.k, one = async (iid: string, name: string, fn: () => Promise<[HealthItem['level'], string, string?]> | [HealthItem['level'], string, string?]): Promise<HealthItem> => { const t = performance.now(); try { const [level, text, fix] = await withTimeout(Promise.resolve(fn()), 20_000, name); return { id: iid, name, level, ok: level !== 'fout', text, fix, ms: Math.round(performance.now() - t) }; } catch (e) { return { id: iid, name, level: 'fout', ok: false, text: errMsg(e), ms: Math.round(performance.now() - t) }; } };
    const items = await Promise.all([
      one('db', 'Database', () => { const i = k.db.integrity(); return i === 'ok' ? ['goed', 'Alle gegevens zijn leesbaar.'] : ['fout', i, 'Zet een back-up terug.']; }),
      one('kluis', 'Kluis', () => { const v = k.vault.verify(); return v.ok ? ['goed', `${k.vault.list().length} geheimen versleuteld opgeslagen.`] : ['fout', `Niet leesbaar: ${v.broken.join(', ')}`, 'Voer deze sleutels opnieuw in.']; }),
      one('audit', 'Auditlogboek', () => { const a = k.audit.verify(); return a.ok ? ['goed', `${a.rows} regels, ongewijzigd.`] : ['fout', `Het logboek is veranderd vanaf regel ${a.brokenAt}.`]; }),
      one('opslag', 'Opslag', async () => { const free = (await k.hardware()).diskFreeMb; return free < 500 ? ['fout', `Nog maar ${fmtBytes(free * 1048576)} vrij.`, 'Maak ruimte vrij.'] : free < 3000 ? ['let op', `${fmtBytes(free * 1048576)} vrij.`] : ['goed', `${fmtBytes(free * 1048576)} vrij.`]; }),
      one('ai', 'AI-modellen', async () => { const m = (await k.ai.allModels()).filter((x) => x.caps.chat && x.ready !== false); return m.length ? ['goed', `${m.length} modellen beschikbaar, waarvan ${m.filter((x) => x.local).length} lokaal.`] : ['let op', 'Er is nog geen AI-model beschikbaar.', 'Voeg bij Modellen een aanbieder of lokaal model toe.']; }),
      one('skills', 'Skills', () => { const bad = k.skills.list().filter((s) => s.enabled && !s.health.ok); return bad.length ? ['let op', bad.map((s) => `${s.name}: ${s.health.text}`).join(' ')] : ['goed', `${k.skills.list().filter((s) => s.enabled).length} skills actief.`]; }),
      one('zandbak', 'Zandbak', async () => { const { runSandboxed } = await import('../skills/sandbox.ts'); const r = await runSandboxed({ code: 'actions.t = async () => typeof process', action: 't', args: {}, broker: async () => null, ctx: { lang: 'nl', settings: {}, timezone: 'UTC' }, timeoutMs: 15_000 }); return r.value === 'undefined' ? ['goed', 'Skills draaien afgeschermd.'] : ['fout', r.error ?? 'De zandbak lekt.']; }),
      one('servers', 'Servers', () => { const l = k.servers.list(), off = l.filter((s) => s.enabled && s.last_error); return !l.length ? ['goed', 'Geen servers gekoppeld.'] : off.length ? ['fout', off.map((s) => `${s.name}: ${s.last_error}`).join(' ')] : ['goed', `${l.length} server(s) bereikbaar.`]; }),
      one('automatisering', 'Automatiseringen', () => { const bad = k.automation.list().filter((a) => a.enabled && a.last_status === 'mislukt'); return bad.length ? ['let op', `Laatst mislukt: ${bad.map((a) => a.name).join(', ')}.`] : ['goed', `${k.automation.list().filter((a) => a.enabled).length} actief.`]; }),
      one('koppelingen', 'Koppelingen', () => { const bad = k.plugins.rows().filter((p) => p.enabled && p.last_error); return bad.length ? ['let op', bad.map((p) => `${p.name}: ${p.last_error}`).join(' ')] : ['goed', 'Geen problemen.']; }),
      one('backup', 'Back-up', () => { const b = this.backups()[0]; if (!b) return ['let op', 'Er is nog geen back-up.', 'Maak een back-up.']; const age = (Date.now() - b.ts) / 86400_000; return age > 7 ? ['let op', `De laatste back-up is ${Math.round(age)} dagen oud.`] : ['goed', `Laatste: ${new Date(b.ts).toLocaleString('nl-NL')}.`]; }),
      one('crashes', 'Crashes', () => { const c = k.settings.state<{ ts: number; code: number }[]>('crashes', []).filter((x) => Date.now() - x.ts < 7 * 86400_000); return c.length ? ['let op', `${c.length} onverwachte herstart(s) deze week.`] : ['goed', 'Geen deze week.']; }),
    ]);
    this.last = { ts: Date.now(), items }; k.bus.emit('maintenance.health', { ok: items.every((i) => i.ok) }); return { ok: items.every((i) => i.ok), items };
  }

  // ---- backups ----------------------------------------------------------------------------------------------------------------
  private snapshot(): Record<string, Buffer> { const tmp = mkdtempSync(join(os.tmpdir(), 'jarvis-bk-')), f = join(tmp, 'jarvis.db'); try { this.k.db.vacuumInto(f); return { 'jarvis.db': readFileSync(f) }; } finally { rmSync(tmp, { recursive: true, force: true }); } }
  /** Local backups are locked with the vault key; the newest is opened again to prove it works. */
  async backup(kind: 'automatisch' | 'handmatig' | 'voor update'): Promise<{ id: string; path: string; size: string }> {
    mkdirSync(this.dir, { recursive: true, mode: 0o700 }); const files = this.snapshot(), blob = pack(files, this.k.vault.exportKey()), path = join(this.dir, `jarvis-${new Date().toISOString().slice(0, 19).replace(/[:T]/g, '-')}-${id('', 4).replace(/^_/, '')}.jbak`); writeFileSync(path, blob, { mode: 0o600 });
    if (sha256(unpack(readFileSync(path), this.k.vault.exportKey())['jarvis.db']) !== sha256(files['jarvis.db'])) { unlinkSync(path); throw new Error('De back-up kon niet worden teruggelezen en is verwijderd.'); }
    const bid = id('bak'); this.k.db.run('INSERT INTO backups(id,ts,path,size,kind,sha256,note) VALUES(?,?,?,?,?,?,?)', bid, Date.now(), path, blob.length, kind, sha256(blob), 'teruggelezen en gecontroleerd'); const auto = this.backups().filter((b) => b.kind === 'automatisch'); for (const b of auto.slice(this.k.settings.all.maintenance.keepBackups)) this.removeBackup(b.id); this.k.bus.emit('maintenance.backup', { id: bid }); return { id: bid, path, size: fmtBytes(blob.length) };
  }
  backups(): any[] { return this.k.db.all('SELECT * FROM backups ORDER BY ts DESC').filter((b) => existsSync(b.path)); }
  removeBackup(bid: string): void { const b = this.k.db.get('SELECT * FROM backups WHERE id=?', bid); if (b?.path.startsWith(this.dir)) rmSync(b.path, { force: true }); this.k.db.run('DELETE FROM backups WHERE id=?', bid); }
  /** For another computer: protected with a password and including the vault key. */
  export(password: string): Buffer { if (!password || password.length < 8) throw new HttpError(400, 'Kies een wachtwoord van minstens 8 tekens voor de back-up.'); this.k.audit.add('user', 'backup.export'); return pack({ ...this.snapshot(), 'vault.key': Buffer.from(this.k.vault.exportKey().toString('base64')) }, password); }
  /** Checks the backup now and puts it back at the next start, before the database opens. */
  scheduleRestore(blob: Buffer, password?: string): void { const files = unpack(blob, password ?? this.k.vault.exportKey()); if (!files['jarvis.db']?.subarray(0, 15).equals(Buffer.from('SQLite format 3'))) throw new HttpError(400, 'Deze back-up bevat geen geldige database.'); const p = join(this.k.dataDir, 'herstel'); rmSync(p, { recursive: true, force: true }); mkdirSync(p, { recursive: true, mode: 0o700 }); for (const [n, b] of Object.entries(files)) writeFileSync(join(p, basename(n)), b, { mode: 0o600 }); writeFileSync(join(p, 'KLAAR'), ''); this.k.audit.add('user', 'backup.restore', 'ingepland'); this.restart(); }
  restore(bid: string): void { const b = this.backups().find((x) => x.id === bid); if (!b) throw new HttpError(404, 'Back-up niet gevonden.'); this.scheduleRestore(readFileSync(b.path)); }
  restart(): void { setTimeout(() => { void this.k.close().finally(() => process.exit(RESTART)); }, 400); }

  // ---- updates --------------------------------------------------------------------------------------------------------------------
  private get feed(): string { return process.env.JARVIS_UPDATE_URL || `https://github.com/${REPO}/releases/latest/download/latest.json`; }
  /** The page with the files for every device; kept in the repository so it can change without a new version. */
  private async page(): Promise<string> { try { const r = await fetch(`https://raw.githubusercontent.com/${REPO}/main/update.json`, { signal: AbortSignal.timeout(8_000) }); const p = r.ok ? String(((await r.json()) as any).page ?? '') : ''; return /^https:\/\/[a-z0-9.-]+\.[a-z]{2,}(\/\S*)?$/i.test(p) ? p : ''; } catch { return ''; } }
  async checkUpdate(): Promise<{ available: boolean; version: string; current: string; notes: string; managed: boolean; url: string; page: string; core?: any }> {
    const r = await fetch(this.feed, { signal: AbortSignal.timeout(15_000) }); if (r.status === 404) return (this.update = { available: false, version: VERSION, current: VERSION, notes: 'Er zijn nog geen releases gepubliceerd.', managed: !!appRoot(), url: `https://github.com/${REPO}/releases`, page: await this.page() }); if (!r.ok) throw new Error(`De updateserver gaf fout ${r.status}.`); const j: any = await r.json(); if (!/^\d+\.\d+\.\d+$/.test(j.version)) throw new Error('Ongeldige update-informatie.');
    return (this.update = { available: cmpVersion(j.version, VERSION) > 0, version: j.version, current: VERSION, notes: String(j.notes ?? ''), managed: !!appRoot(), url: `https://github.com/${REPO}/releases/tag/v${j.version}`, page: await this.page(), core: j.core });
  }
  /** Backup, download, verify, self-test in a separate folder with a copy of the data, and only then switch over. */
  installUpdate(): { task: string } {
    const root = appRoot(); if (!root) throw new HttpError(409, 'Deze installatie werkt zichzelf niet via JARVIS bij. De desktop-app werkt bij via zijn eigen installatieprogramma; vanuit de broncode gebruik je git pull.');
    return { task: this.k.tasks.start({ title: 'JARVIS bijwerken', kind: 'update' }, async (h) => {
      h.step('Nieuwe versie zoeken'); const u: any = await this.checkUpdate(); if (!u.available) return { tekst: 'JARVIS is al actueel.' }; if (!u.core?.file || !/^[0-9a-f]{64}$/.test(u.core.sha256)) throw new Error('Deze release bevat geen pakket voor deze installatie.');
      h.step('Back-up maken'); h.progress(0.1); await this.backup('voor update'); h.step(`Versie ${u.version} downloaden`); h.progress(0.2); const r = await fetch(new URL(u.core.file, this.feed), { signal: h.signal }); if (!r.ok) throw new Error(`Downloaden mislukt (${r.status}).`); const buf = Buffer.from(await r.arrayBuffer()); if (createHash('sha256').update(buf).digest('hex') !== u.core.sha256) throw new Error('Het controlegetal van de update klopt niet. Er is niets veranderd.');
      const stage = join(root, 'versions', `.${u.version}`), target = join(root, 'versions', u.version), arc = join(root, `update-${u.version}.tgz`); rmSync(stage, { recursive: true, force: true }); mkdirSync(stage, { recursive: true }); writeFileSync(arc, buf);
      try {
        h.step('Uitpakken'); h.progress(0.5); const x = await exec('tar', ['-xzf', arc, '-C', stage], { timeoutMs: 180_000 }); if (x.code !== 0) throw new Error(`Uitpakken mislukt: ${x.stderr}`);
        h.step('Nieuwe versie testen in een aparte omgeving'); h.progress(0.65); const data = mkdtempSync(join(os.tmpdir(), 'jarvis-staging-')); try { this.k.db.vacuumInto(join(data, 'jarvis.db')); writeFileSync(join(data, 'vault.key'), this.k.vault.exportKey().toString('base64'), { mode: 0o600 }); const t = await exec(process.execPath, [join(stage, 'dist', 'jarvis.mjs'), 'selftest', '--data', data], { timeoutMs: 180_000, signal: h.signal }); if (t.code !== 0) throw new Error(`De nieuwe versie slaagt niet voor de zelftest. Er is niets veranderd. ${(t.stdout + t.stderr).trim().slice(-600)}`); } finally { rmSync(data, { recursive: true, force: true }); }
        rmSync(target, { recursive: true, force: true }); renameSync(stage, target); h.step('Overschakelen'); h.progress(0.95); writeFileSync(join(root, 'previous.txt'), currentVersion(root) ?? VERSION); writeFileSync(join(root, 'probation.txt'), u.version); activate(root, u.version); this.k.audit.add('user', 'update.install', `${VERSION} → ${u.version}`); this.restart(); return { tekst: `Versie ${u.version} is geïnstalleerd. JARVIS start opnieuw.` };
      } finally { rmSync(stage, { recursive: true, force: true }); rmSync(arc, { force: true }); }
    }).id };
  }
  rollback(): string { const root = appRoot(); if (!root) throw new HttpError(409, 'Terugzetten kan alleen bij een installatie met het installatiescript.'); const v = rollbackTo(root); this.k.audit.add('user', 'update.rollback', `${VERSION} → ${v}`); this.restart(); return v; }
}
export function rollbackTo(root: string): string { const cur = currentVersion(root), have = readdirSync(join(root, 'versions')).filter((v) => /^\d/.test(v) && v !== cur), prev = existsSync(join(root, 'previous.txt')) ? readFileSync(join(root, 'previous.txt'), 'utf8').trim() : ''; const v = have.includes(prev) ? prev : have.filter((x) => !cur || cmpVersion(x, cur) < 0).sort(cmpVersion).at(-1); if (!v) throw new HttpError(404, 'Er is geen eerdere versie op deze computer.'); activate(root, v); rmSync(join(root, 'probation.txt'), { force: true }); return v; }
void [cpSync, statSync, dirname];
