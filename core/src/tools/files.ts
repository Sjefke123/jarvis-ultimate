import { cpSync, existsSync, lstatSync, mkdirSync, openSync, readSync, closeSync, readdirSync, readFileSync, realpathSync, renameSync, rmSync, statSync, writeFileSync } from 'node:fs';
import os from 'node:os';
import { basename, dirname, extname, isAbsolute, join, parse, relative, resolve, sep } from 'node:path';
import type { Db } from '../lib/db.ts';
import type { SettingsStore } from '../config.ts';
import { HttpError } from '../lib/http.ts';
import { cmpVersion, fmtBytes, id } from '../lib/util.ts';

const WIN = process.platform === 'win32', MAC = process.platform === 'darwin';
const SENSITIVE = [/[\\/]\.ssh([\\/]|$)/i, /[\\/]\.gnupg([\\/]|$)/i, /[\\/]\.aws[\\/]credentials/i, /[\\/]\.(netrc|pgpass|git-credentials)$/i, /[\\/]\.kube[\\/]config$/i, /[\\/]\.docker[\\/]config\.json$/i, /[\\/](Login Data|Cookies|key4\.db|logins\.json|Web Data)$/i, /* macOS keeps /etc under /private and does not care about capitals */ /^(\/private)?\/etc\/(shadow|gshadow|sudoers|master\.passwd)/i, /[\\/]Library[\\/]Keychains([\\/]|$)/i, /^\/private\/var\/db\/dslocal([\\/]|$)/i, /^\/(proc|sys|dev)([\\/]|$)/, /[\\/]System32[\\/]config([\\/]|$)/i, /[\\/]Microsoft[\\/](Credentials|Protect|Vault)([\\/]|$)/i, /[\\/](id_rsa|id_ed25519|id_ecdsa)$/i, /\.(kdbx|pfx|p12|keystore|jks)$/i];
const SYSTEM_WRITE = WIN ? [/^[a-z]:[\\/]windows([\\/]|$)/i, /^[a-z]:[\\/]program files/i, /^[a-z]:[\\/]?$/i] : MAC ? [/^(\/private)?\/(bin|sbin|usr|etc|var\/(db|lib|root)|System|Library)([\\/]|$)/i, /^\/$/] : [/^\/(bin|boot|lib|lib64|sbin|usr|etc|run|var\/lib)([\\/]|$)/, /^\/$/];
const SKIP = new Set(['node_modules', '.git', '.cache', 'AppData', '$Recycle.Bin', 'System Volume Information', '__pycache__', '.venv', '.gradle', '.npm']);
export const TYPES: Record<string, string[]> = {
  Afbeeldingen: ['jpg', 'jpeg', 'png', 'gif', 'webp', 'bmp', 'svg', 'heic', 'tif', 'tiff', 'raw', 'ico'], Documenten: ['pdf', 'doc', 'docx', 'odt', 'txt', 'md', 'rtf', 'epub'], Spreadsheets: ['xls', 'xlsx', 'ods', 'csv'], Presentaties: ['ppt', 'pptx', 'odp', 'key'],
  Video: ['mp4', 'mkv', 'mov', 'avi', 'webm', 'm4v'], Muziek: ['mp3', 'wav', 'flac', 'ogg', 'm4a', 'aac', 'opus'], Archieven: ['zip', 'rar', '7z', 'tar', 'gz', 'xz', 'bz2', 'iso'], Installatiebestanden: ['exe', 'msi', 'deb', 'rpm', 'dmg', 'pkg', 'apk', 'appimage'], Code: ['js', 'ts', 'py', 'java', 'kt', 'c', 'cpp', 'cs', 'go', 'rs', 'php', 'rb', 'sh', 'ps1', 'html', 'css', 'json', 'yml', 'yaml', 'xml', 'sql'],
};
export const typeOf = (name: string): string => Object.entries(TYPES).find(([, e]) => e.includes(extname(name).slice(1).toLowerCase()))?.[0] ?? 'Overig';

export interface PathInfo { path: string; inside: boolean }
export interface PlanItem { from: string; to: string; size: number }

/** All file work goes through here: allowed folders, protected paths, and a copy of the old state before every change. */
export class Files {
  private db: Db; private settings: SettingsStore; private dataDir: string;
  constructor(db: Db, settings: SettingsStore, dataDir: string) { this.db = db; this.settings = settings; this.dataDir = realish(dataDir); }

  get workspace(): string { const w = this.settings.all.files.workspace; if (!existsSync(w)) mkdirSync(w, { recursive: true }); return w; }

  /** Turns user or model input into a real path, following links so that a link cannot lead outside unnoticed. */
  locate(input: string): PathInfo {
    let p = String(input ?? '').trim().replace(/^["']|["']$/g, '');
    if (!p || p.includes('\0')) throw new HttpError(400, 'Geef een pad op.');
    const home = os.homedir();
    p = p.replace(/^~(?=$|[\\/])/, home).replace(/^\$HOME(?=$|[\\/])/, home).replace(/^%USERPROFILE%/i, home);
    const known: Record<string, string> = { downloads: 'Downloads', documenten: 'Documents', documents: 'Documents', bureaublad: 'Desktop', desktop: 'Desktop', afbeeldingen: 'Pictures', pictures: 'Pictures', muziek: 'Music', 'video\'s': 'Videos', videos: 'Videos' };
    if (!isAbsolute(p)) { const first = p.split(/[\\/]/)[0], k = known[first.toLowerCase()]; p = k && existsSync(join(home, k)) && !existsSync(join(this.workspace, first)) ? join(home, k, p.slice(first.length)) : join(this.workspace, p); }
    const real = realish(resolve(p));
    if (SENSITIVE.some((r) => r.test(real)) || within(this.dataDir, real)) throw new HttpError(403, 'Dit pad bevat sleutels, wachtwoorden of systeemgegevens. JARVIS opent dit nooit.', 'sensitive_path');
    return { path: real, inside: [this.workspace, ...this.settings.all.files.roots].some((r) => within(realish(resolve(r)), real)) };
  }
  /** Extra guard for changes: system folders are never written. */
  writable(input: string): PathInfo {
    const l = this.locate(input);
    if (SYSTEM_WRITE.some((r) => r.test(l.path)) || l.path === os.homedir()) throw new HttpError(403, 'Systeemmappen worden niet door JARVIS gewijzigd.', 'system_path');
    return l;
  }

  list(p: string, o: { hidden?: boolean; limit?: number } = {}): any {
    const { path } = this.locate(p); if (!existsSync(path)) throw new HttpError(404, `Map niet gevonden: ${path}`);
    const rows = readdirSync(path, { withFileTypes: true }).filter((e) => o.hidden || !e.name.startsWith('.')).map((e) => { let size = 0, mtime = 0; try { const s = statSync(join(path, e.name)); size = s.size; mtime = s.mtimeMs; } catch { /* no access */ } return { name: e.name, type: e.isDirectory() ? 'map' : 'bestand', size: e.isDirectory() ? undefined : size, sizeText: e.isDirectory() ? undefined : fmtBytes(size), modified: new Date(mtime).toISOString().slice(0, 16) }; });
    rows.sort((a, b) => (a.type === b.type ? a.name.localeCompare(b.name) : a.type === 'map' ? -1 : 1));
    return { path, total: rows.length, items: rows.slice(0, o.limit ?? 200) };
  }

  *walk(root: string, max = 60_000, until = Date.now() + 15_000): Generator<{ path: string; name: string; size: number; mtime: number }> {
    const todo = [root]; let n = 0;
    while (todo.length) {
      const d = todo.pop()!; let es; try { es = readdirSync(d, { withFileTypes: true }); } catch { continue; }
      for (const e of es) {
        if (++n > max || Date.now() > until) return;
        const p = join(d, e.name);
        if (e.isSymbolicLink()) continue;
        if (e.isDirectory()) { if (!SKIP.has(e.name) && !within(this.dataDir, p)) todo.push(p); } else if (!SENSITIVE.some((r) => r.test(p))) { try { const s = statSync(p); yield { path: p, name: e.name, size: s.size, mtime: s.mtimeMs }; } catch { /* vanished */ } }
      }
    }
  }
  search(o: { root?: string; name?: string; content?: string; type?: string; minMb?: number; days?: number; sort?: 'naam' | 'grootte' | 'datum'; limit?: number }): any {
    const { path: root } = this.locate(o.root ?? '~'), limit = Math.min(o.limit ?? 50, 300), re = o.name ? globRe(o.name) : null, needle = o.content?.toLowerCase(), out: any[] = [];
    let scanned = 0;
    for (const f of this.walk(root)) {
      scanned++;
      if (re && !re.test(f.name)) continue;
      if (o.type && typeOf(f.name).toLowerCase() !== o.type.toLowerCase() && extname(f.name).slice(1).toLowerCase() !== o.type.toLowerCase().replace(/^\./, '')) continue;
      if (o.minMb && f.size < o.minMb * 1048576) continue;
      if (o.days && Date.now() - f.mtime > o.days * 86400_000) continue;
      if (needle) { if (f.size > 5 << 20 || !looksText(f.path)) continue; const t = readFileSync(f.path, 'utf8'), i = t.toLowerCase().indexOf(needle); if (i < 0) continue; out.push({ ...f, line: t.slice(0, i).split('\n').length, match: t.slice(Math.max(0, i - 60), i + needle.length + 80).replace(/\s+/g, ' ') }); } else out.push(f);
      if (needle && out.length >= limit) break;
    }
    if (o.sort === 'grootte') out.sort((a, b) => b.size - a.size); else if (o.sort === 'datum' || !o.sort) out.sort((a, b) => b.mtime - a.mtime); else out.sort((a, b) => a.name.localeCompare(b.name));
    return { root, scanned, found: out.length, items: out.slice(0, limit).map(({ mtime, size, name: _n, ...r }) => ({ ...r, size: fmtBytes(size), modified: new Date(mtime).toISOString().slice(0, 16) })) };
  }
  read(p: string, o: { from?: number; lines?: number } = {}): any {
    const { path } = this.locate(p); if (!existsSync(path)) throw new HttpError(404, `Bestand niet gevonden: ${path}`);
    const s = statSync(path); if (s.isDirectory()) return this.list(p);
    if (!looksText(path)) throw new HttpError(415, `${basename(path)} is geen tekstbestand (${fmtBytes(s.size)}).`);
    const max = this.settings.all.files.maxReadKb * 1024, fd = openSync(path, 'r'), b = Buffer.alloc(Math.min(s.size, max)); readSync(fd, b, 0, b.length, 0); closeSync(fd);
    const all = b.toString('utf8').replace(/^\uFEFF/, '').split(/\r?\n/), from = Math.max(1, o.from ?? 1), sel = all.slice(from - 1, o.lines ? from - 1 + o.lines : undefined);
    return { path, size: s.size, lines: all.length, truncated: s.size > max, text: sel.join('\n') };
  }
  info(p: string): any { const { path, inside } = this.locate(p); const s = lstatSync(path); return { path, inside, type: s.isDirectory() ? 'map' : typeOf(path), size: s.isDirectory() ? this.sizeOf(path) : s.size, created: new Date(s.birthtimeMs).toISOString(), modified: new Date(s.mtimeMs).toISOString() }; }
  sizeOf(dir: string): number { let n = 0; for (const f of this.walk(dir)) n += f.size; return n; }

  // ---- changes ------------------------------------------------------------------------------------------------
  /** Keeps a copy so that the change can be undone. */
  private keep(path: string, op: string, actor: string, note = ''): string {
    const uid = id('undo'), dir = join(this.dataDir, 'undo', uid); let backup: string | null = null;
    if (existsSync(path) && this.settings.all.files.backupBeforeChange) { const s = statSync(path), size = s.isDirectory() ? this.sizeOf(path) : s.size; if (size > 500 << 20) { if (op !== 'maken') throw new HttpError(413, `${basename(path)} is te groot (${fmtBytes(size)}) om vooraf een reservekopie te maken. Doe dit zelf of zet reservekopieën uit bij Bestanden.`); } else { mkdirSync(dir, { recursive: true }); backup = join(dir, basename(path)); cpSync(path, backup, { recursive: true, preserveTimestamps: true }); } }
    this.db.run('INSERT INTO undo(id,ts,actor,op,path,backup,note) VALUES(?,?,?,?,?,?,?)', uid, Date.now(), actor, op, path, backup, note);
    return uid;
  }
  write(p: string, text: string, actor: string, mode: 'maken' | 'overschrijven' | 'toevoegen' = 'overschrijven'): any {
    const { path } = this.writable(p), had = existsSync(path);
    if (had && statSync(path).isDirectory()) throw new HttpError(400, 'Dit is een map.');
    if (had && mode === 'maken') throw new HttpError(409, `${basename(path)} bestaat al.`);
    mkdirSync(dirname(path), { recursive: true });
    const undo = this.keep(path, had ? 'wijzigen' : 'maken', actor), tmp = `${path}.jarvis-tmp`;
    writeFileSync(tmp, mode === 'toevoegen' && had ? readFileSync(path, 'utf8') + text : text); renameSync(tmp, path);
    return { path, size: statSync(path).size, action: had ? 'gewijzigd' : 'gemaakt', undo };
  }
  replace(p: string, find: string, by: string, actor: string, all = false): any {
    const { path } = this.writable(p), t = readFileSync(path, 'utf8'), n = find ? t.split(find).length - 1 : 0;
    if (!n) throw new HttpError(404, 'De te vervangen tekst staat niet in het bestand.');
    if (n > 1 && !all) throw new HttpError(409, `De tekst komt ${n} keer voor. Geef een langer, uniek stuk op of kies alles vervangen.`);
    return { ...this.write(p, all ? t.split(find).join(by) : t.replace(find, () => by), actor), replaced: all ? n : 1 };
  }
  mkdir(p: string, actor: string): any { const { path } = this.writable(p); if (existsSync(path)) return { path, action: 'bestond al' }; const undo = this.keep(path, 'maken', actor); mkdirSync(path, { recursive: true }); return { path, action: 'gemaakt', undo }; }
  move(from: string, to: string, actor: string, copy = false): any {
    const a = this.writable(from).path; let b = this.writable(to).path;
    if (!existsSync(a)) throw new HttpError(404, `Niet gevonden: ${a}`);
    if (existsSync(b) && statSync(b).isDirectory()) b = join(b, basename(a));
    if (within(a, b)) throw new HttpError(400, 'Een map kan niet in zichzelf worden geplaatst.');
    if (existsSync(b)) b = free(b);
    mkdirSync(dirname(b), { recursive: true });
    if (copy) { cpSync(a, b, { recursive: true, preserveTimestamps: true }); this.db.run('INSERT INTO undo(id,ts,actor,op,path,backup,note) VALUES(?,?,?,?,?,?,?)', id('undo'), Date.now(), actor, 'maken', b, null, 'kopie'); } else { mv(a, b); this.db.run('INSERT INTO undo(id,ts,actor,op,path,backup,note) VALUES(?,?,?,?,?,?,?)', id('undo'), Date.now(), actor, 'verplaatsen', b, a, ''); }
    return { from: a, to: b, action: copy ? 'gekopieerd' : 'verplaatst' };
  }
  /** Deletes to the JARVIS trash; nothing is lost until the trash is emptied. */
  remove(p: string, actor: string): any {
    const { path } = this.writable(p); if (!existsSync(path)) throw new HttpError(404, `Niet gevonden: ${path}`);
    if ([this.workspace, ...this.settings.all.files.roots].some((r) => realish(resolve(r)) === path || within(path, realish(resolve(r))))) throw new HttpError(403, 'Een hoofdmap wordt niet verwijderd.');
    const uid = id('undo'), dir = join(this.dataDir, 'undo', uid), dest = join(dir, basename(path)); mkdirSync(dir, { recursive: true }); mv(path, dest);
    this.db.run('INSERT INTO undo(id,ts,actor,op,path,backup,note) VALUES(?,?,?,?,?,?,?)', uid, Date.now(), actor, 'verwijderen', path, dest, '');
    return { path, action: 'naar de prullenbak van JARVIS', undo: uid };
  }
  undo(uid: string): any {
    const u = this.db.get('SELECT * FROM undo WHERE id=?', uid); if (!u) throw new HttpError(404, 'Actie niet gevonden.');
    if (u.undone) throw new HttpError(409, 'Dit is al ongedaan gemaakt.');
    if (u.op === 'verplaatsen') { if (!existsSync(u.path)) throw new HttpError(410, 'Het bestand staat niet meer op de nieuwe plek.'); mkdirSync(dirname(u.backup), { recursive: true }); mv(u.path, existsSync(u.backup) ? free(u.backup) : u.backup); }
    else if (u.op === 'verwijderen') { if (!existsSync(u.backup)) throw new HttpError(410, 'Dit staat niet meer in de prullenbak.'); mkdirSync(dirname(u.path), { recursive: true }); mv(u.backup, existsSync(u.path) ? free(u.path) : u.path); }
    else if (u.op === 'wijzigen') { if (!u.backup || !existsSync(u.backup)) throw new HttpError(410, 'Er is geen reservekopie van de oude versie.'); cpSync(u.backup, u.path, { recursive: true, preserveTimestamps: true }); }
    else if (existsSync(u.path)) { const dir = join(this.dataDir, 'undo', uid); mkdirSync(dir, { recursive: true }); mv(u.path, free(join(dir, basename(u.path)))); }
    this.db.run('UPDATE undo SET undone=1 WHERE id=?', uid);
    return { path: u.path, action: 'ongedaan gemaakt' };
  }
  undoList(limit = 100): any[] { return this.db.all('SELECT * FROM undo ORDER BY ts DESC LIMIT ?', limit); }
  /** Removes trash and old copies after the given number of days. */
  emptyTrash(days = 30): { removed: number; bytes: number } {
    let removed = 0, bytes = 0;
    for (const u of this.db.all('SELECT * FROM undo WHERE ts<?', Date.now() - days * 86400_000)) { const d = join(this.dataDir, 'undo', u.id); if (existsSync(d)) { bytes += this.sizeOf2(d); rmSync(d, { recursive: true, force: true }); removed++; } this.db.run('DELETE FROM undo WHERE id=?', u.id); }
    return { removed, bytes };
  }
  private sizeOf2(d: string): number { let n = 0; for (const e of readdirSync(d, { recursive: true }) as string[]) { try { n += statSync(join(d, e)).size; } catch { /* gone */ } } return n; }

  // ---- organising -----------------------------------------------------------------------------------------------
  /** Makes a plan first; files are only moved after approval of that plan. Only loose files directly in the folder are touched. */
  planOrganize(p: string, by: 'type' | 'maand' | 'extensie' = 'type'): { root: string; moves: PlanItem[]; summary: Record<string, number> } {
    const { path: root } = this.writable(p), moves: PlanItem[] = [], summary: Record<string, number> = {};
    for (const e of readdirSync(root, { withFileTypes: true })) {
      if (!e.isFile() || e.name.startsWith('.') || /\.(part|crdownload|tmp|download)$/i.test(e.name)) continue;
      const f = join(root, e.name), s = statSync(f), d = new Date(s.mtimeMs);
      const dir = by === 'type' ? typeOf(e.name) : by === 'maand' ? `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}` : extname(e.name).slice(1).toLowerCase() || 'zonder-extensie';
      moves.push({ from: f, to: join(root, dir, e.name), size: s.size }); summary[dir] = (summary[dir] ?? 0) + 1;
    }
    return { root, moves, summary };
  }
  applyOrganize(plan: { moves: PlanItem[] }, actor: string): { moved: number; failed: string[] } { let moved = 0; const failed: string[] = []; for (const m of plan.moves) { try { this.move(m.from, m.to, actor); moved++; } catch (e) { failed.push(`${basename(m.from)}: ${(e as Error).message}`); } } return { moved, failed }; }
  duplicates(p: string, hash: (b: Buffer) => string): any {
    const { path: root } = this.locate(p), bySize = new Map<number, string[]>();
    for (const f of this.walk(root)) if (f.size > 1024 && f.size < 200 << 20) bySize.set(f.size, [...(bySize.get(f.size) ?? []), f.path]);
    const groups: { size: string; waste: number; files: string[] }[] = [];
    for (const [size, files] of bySize) { if (files.length < 2) continue; const h = new Map<string, string[]>(); for (const f of files.slice(0, 40)) { const k = hash(readFileSync(f)); h.set(k, [...(h.get(k) ?? []), f]); } for (const g of h.values()) if (g.length > 1) groups.push({ size: fmtBytes(size), waste: size * (g.length - 1), files: g }); }
    groups.sort((a, b) => b.waste - a.waste);
    return { root, groups: groups.slice(0, 50).map((g) => ({ ...g, waste: fmtBytes(g.waste) })), wasted: fmtBytes(groups.reduce((n, g) => n + g.waste, 0)) };
  }
}

export function within(root: string, p: string): boolean { const r = relative(root, p); return r === '' || (!r.startsWith('..') && !isAbsolute(r)); }
/** Real path of the part that exists, plus the rest. */
export function realish(p: string): string { let cur = resolve(p); const rest: string[] = []; while (!existsSync(cur) && parse(cur).root !== cur) { rest.unshift(basename(cur)); cur = dirname(cur); } try { cur = realpathSync(cur); } catch { /* no access */ } return rest.length ? join(cur, ...rest) : cur; }
function free(p: string): string { const { dir, name, ext } = parse(p); for (let i = 2; ; i++) { const q = join(dir, `${name} (${i})${ext}`); if (!existsSync(q)) return q; } }
function mv(a: string, b: string): void { try { renameSync(a, b); } catch (e: any) { if (e.code !== 'EXDEV') throw e; cpSync(a, b, { recursive: true, preserveTimestamps: true }); rmSync(a, { recursive: true, force: true }); } }
export function globRe(g: string): RegExp { return /[*?]/.test(g) ? new RegExp('^' + g.replace(/[.+^${}()|[\]\\]/g, '\\$&').replace(/\*/g, '.*').replace(/\?/g, '.') + '$', 'i') : new RegExp(g.replace(/[.*+?^${}()|[\]\\]/g, '\\$&'), 'i'); }
export function looksText(p: string): boolean { try { const fd = openSync(p, 'r'), b = Buffer.alloc(4096), n = readSync(fd, b, 0, 4096, 0); closeSync(fd); for (let i = 0; i < n; i++) if (b[i] === 0) return false; return true; } catch { return false; } }
export { sep, cmpVersion };
