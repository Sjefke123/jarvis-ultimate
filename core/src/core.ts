import { existsSync, mkdirSync, readdirSync, renameSync, rmSync, readFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import os from 'node:os';
import { SettingsStore } from './config.ts';
import { Bus } from './lib/bus.ts';
import { Db } from './lib/db.ts';
import { Logger, type Log } from './lib/log.ts';
import { Tasks } from './lib/tasks.ts';
import { Devices } from './lib/devices.ts';
import { errMsg, id } from './lib/util.ts';
import { Audit } from './security/audit.ts';
import { Auth } from './security/auth.ts';
import { Permissions } from './security/permissions.ts';
import { Vault } from './security/vault.ts';
import { LocalEngine } from './ai/local.ts';
import { AiRouter } from './ai/router.ts';
import { detectHardware, type Hardware } from './ai/hardware.ts';
import { MemoryEngine } from './memory/memory.ts';
import { Learning } from './memory/learning.ts';
import { Tools, type ToolCtx } from './tools/registry.ts';
import { Files } from './tools/files.ts';
import { Web } from './tools/web.ts';
import { Browser } from './tools/browser.ts';
import { builtinTools } from './tools/builtin.ts';
import { Servers } from './server/servers.ts';
import { Skills } from './skills/store.ts';
import { Factory } from './skills/factory.ts';
import { Market } from './skills/market.ts';
import { Levels } from './skills/levels.ts';
import { Runner } from './agents/runner.ts';
import { Chat } from './agents/chat.ts';
import { quick } from './agents/quick.ts';
import { Automations } from './automation/engine.ts';
import { Plugins } from './integrations/plugins.ts';
import { Projects } from './projects/builder.ts';
import { Maintenance } from './maintenance/maintenance.ts';
import { restoreFiles } from './maintenance/backup.ts';
import { Voice } from './voice/voice.ts';

/** Folder with skills/, marketplace/ and dashboard/: `dist` when built, the repository when running from source. */
export function resourceDir(): string { const here = dirname(fileURLToPath(import.meta.url)); return existsSync(join(here, 'skills')) && !existsSync(join(here, 'core.ts')) ? here : join(here, '..', '..'); }
export function defaultDataDir(): string { return process.env.JARVIS_DATA || (process.platform === 'win32' ? join(process.env.LOCALAPPDATA || join(os.homedir(), 'AppData', 'Local'), 'Jarvis') : process.platform === 'darwin' ? join(os.homedir(), 'Library', 'Application Support', 'Jarvis') : join(process.env.XDG_DATA_HOME || join(os.homedir(), '.local', 'share'), 'jarvis')); }

/** Everything wired together. One instance per data folder. */
export class Core {
  readonly dataDir: string; readonly osName = process.platform === 'win32' ? 'Windows' : process.platform === 'darwin' ? 'macOS' : 'Linux'; readonly startedAt = Date.now();
  readonly bus = new Bus(); readonly logger: Logger; readonly log: Log; readonly db: Db; readonly vault: Vault; readonly settings: SettingsStore; readonly audit: Audit; readonly perms: Permissions; readonly auth: Auth;
  readonly local: LocalEngine; readonly ai: AiRouter; readonly memory: MemoryEngine; readonly learning: Learning; readonly files: Files; readonly web: Web; readonly browser: Browser; readonly servers: Servers; readonly tools: Tools;
  readonly skills: Skills; readonly factory: Factory; readonly market: Market; readonly levels: Levels; readonly runner: Runner; readonly chat: Chat; readonly tasks: Tasks; readonly automation: Automations; readonly plugins: Plugins; readonly projects: Projects; readonly maintenance: Maintenance; readonly voice: Voice; readonly devices: Devices;
  private closed = false;

  constructor(dataDir: string, o: { quiet?: boolean } = {}) {
    this.dataDir = dataDir; mkdirSync(dataDir, { recursive: true, mode: 0o700 }); const restored = this.pendingRestore();
    this.logger = new Logger(join(dataDir, 'logs'), this.bus, o.quiet); this.log = this.logger.scope('kern'); this.db = new Db(join(dataDir, 'jarvis.db')); this.vault = new Vault(this.db, join(dataDir, 'vault.key')); this.settings = new SettingsStore(this.db, this.bus);
    const tz = (): void => { process.env.TZ = this.settings.all.general.timezone; }; tz(); this.audit = new Audit(this.db, this.bus); this.perms = new Permissions(this.db, this.bus, this.audit); this.auth = new Auth(this.db, this.audit);
    this.local = new LocalEngine(dataDir, () => this.settings.all.local, this.logger.scope('lokaal'), this.bus); this.ai = new AiRouter(this.db, this.vault, this.settings, this.local, this.logger.scope('ai'), this.bus);
    this.memory = new MemoryEngine(this.db, this.bus, this.logger.scope('geheugen'), this.settings, this.ai); this.learning = new Learning(this.db, this.bus, this.logger.scope('leren'), this.settings, this.ai, this.memory);
    this.tools = new Tools(this.perms, this.audit, this.bus); this.files = new Files(this.db, this.settings, dataDir); this.servers = new Servers(this.db, this.bus, this.logger.scope('servers'), this.vault, this.settings); this.browser = new Browser(dataDir);
    const plug = (t: string) => this.plugins.active(t); this.web = new Web({ searx: () => { const r = plug('searx'); return r ? this.plugins.config(r).url : null; }, braveKey: () => { const r = plug('brave'); return r ? this.plugins.key(r) || null : null; }, freeLlm: () => { const r = this.db.get("SELECT * FROM providers WHERE type='freellmapi' AND enabled=1 ORDER BY priority DESC"); return r ? { base: r.base_url, key: r.secret ? this.vault.get(r.secret) ?? '' : '' } : null; } });
    const notify = this.notify.bind(this); this.servers.notify = notify; this.tasks = new Tasks(this.db, this.bus); this.devices = new Devices(this.db, this.bus);
    this.skills = new Skills({ db: this.db, bus: this.bus, log: this.logger.scope('skills'), audit: this.audit, perms: this.perms, vault: this.vault, settings: this.settings, ai: this.ai, memory: this.memory, files: this.files, servers: this.servers, tools: this.tools, notify });
    this.factory = new Factory(this); this.market = new Market(this.skills, this.settings, join(resourceDir(), 'marketplace')); this.levels = new Levels(this); this.automation = new Automations(this); this.plugins = new Plugins(this); this.projects = new Projects(this); this.voice = new Voice(this);
    this.tools.add(...builtinTools(this)); this.maintenance = new Maintenance(this); this.runner = new Runner(this); this.chat = new Chat(this); this.skills.syncBuiltins(join(resourceDir(), 'skills'));
    this.bus.on('settings.changed', tz); this.bus.on('learning.suggestion', (e) => notify('JARVIS heeft een voorstel', e.data.title, 'info', { page: 'learning' })); this.bus.on('plugins.changed', () => undefined);
    if (restored) { this.audit.add('system', 'backup.restore', 'teruggezet', 'ok', restored); notify('Back-up teruggezet', `De vorige gegevens staan in ${restored}.`, 'info'); }
  }
  private pendingRestore(): string | null { const p = join(this.dataDir, 'herstel'); if (!existsSync(join(p, 'KLAAR'))) return null; const files = Object.fromEntries(readdirSync(p).filter((f) => f !== 'KLAAR').map((f) => [f, readFileSync(join(p, f))])), keep = restoreFiles(this.dataDir, files); rmSync(p, { recursive: true, force: true }); return keep; }

  /** Background work: only for the running service, not for command line use. */
  start(): void {
    this.servers.start(); this.automation.start(); this.maintenance.start();
    const crash = process.env.JARVIS_LAST_EXIT; if (crash && !['0', '75'].includes(crash)) { const l = this.settings.state<{ ts: number; code: number }[]>('crashes', []); l.push({ ts: Date.now(), code: Number(crash) }); this.settings.setState('crashes', l.slice(-50)); this.bus.emit('maintenance.issue', { title: 'JARVIS is onverwacht herstart', detail: `Afsluitcode ${crash}` }); }
    setTimeout(() => { void this.firstModels().catch((e) => this.log.debug('Zoeken naar AI lukte niet', errMsg(e))); }, 1500).unref();
  }
  /** Finds AI that already runs on this computer, so it works without setup. Never adds one that needs a key. */
  private async firstModels(): Promise<void> { const seen = this.settings.state<string[]>('autoProviders', []); for (const d of await this.ai.discover()) if (!d.known && !d.needsKey && !seen.includes(d.baseUrl)) { this.ai.save({ type: d.type, name: d.name, baseUrl: d.baseUrl }); this.settings.setState('autoProviders', [...seen, d.baseUrl]); this.notify(`${d.name} gevonden`, 'JARVIS gebruikt deze AI nu ook. Je kunt hem uitzetten bij Modellen.', 'info'); } }

  notify(title: string, body = '', level: 'info' | 'warn' | 'error' = 'info', data: any = {}): void {
    const n = { id: id('ntf'), ts: Date.now(), title: String(title).slice(0, 160), body: String(body).slice(0, 2000), level, data }; this.db.run('INSERT INTO notifications(id,ts,title,body,level,data,read) VALUES(?,?,?,?,?,?,0)', n.id, n.ts, n.title, n.body, level, JSON.stringify(data)); const { quietFrom: a, quietTo: b } = this.settings.all.automation, t = new Date().toTimeString().slice(0, 5), quiet = !!a && !!b && (a < b ? t >= a && t < b : t >= a || t < b); this.bus.emit('notification', { ...n, quiet: quiet && level !== 'error' }); if (!quiet || level === 'error') this.plugins?.notifyAll(n.title, n.body, level);
  }
  hardware(fresh = false): Promise<Hardware> { return detectHardware(this.dataDir, fresh); }
  quick(text: string, c: ToolCtx): Promise<any> { return quick(this, text, c); }

  async securityReport(): Promise<{ score: number; items: { id: string; name: string; ok: boolean; text: string; fix?: string }[] }> {
    const s = this.settings.all, net = s.network, open = net.host !== '127.0.0.1' && net.host !== 'localhost', v = this.vault.verify(), a = this.audit.verify(), loose = this.perms.policies().filter((p) => p.effect === 'allow' && ['high', 'critical'].includes(this.perms.def(p.permission).risk)), pw = this.servers.rows().filter((r) => r.auth === 'password' && r.kind === 'ssh'), old = this.auth.sessions().filter((x) => Date.now() - x.last_seen > 60 * 86400_000), bad = this.skills.list().filter((x) => x.enabled && x.scan?.verdict && x.scan.verdict !== 'veilig'), b = this.maintenance.backups()[0];
    const items = [
      { id: 'owner', name: 'Wachtwoord', ok: this.auth.hasOwner(), text: this.auth.hasOwner() ? 'JARVIS is beveiligd met een wachtwoord.' : 'Er is nog geen wachtwoord ingesteld.', fix: 'Rond de eerste start af.' },
      { id: 'vault', name: 'Kluis', ok: v.ok, text: v.ok ? `${this.vault.list().length} geheimen versleuteld (AES-256-GCM). Sleutel in ${this.vault.keySource === 'env' ? 'de beveiligde opslag van het systeem' : 'een afgeschermd bestand'}.` : `Niet leesbaar: ${v.broken.join(', ')}` },
      { id: 'audit', name: 'Auditlogboek', ok: a.ok, text: a.ok ? `${a.rows} regels, keten klopt.` : `Regel ${a.brokenAt} is gewijzigd.` },
      { id: 'net', name: 'Netwerk', ok: !net.allowPlainLan, text: open ? (net.allowPlainLan ? 'Onversleutelde verbindingen in je netwerk zijn toegestaan.' : 'Bereikbaar in je netwerk, alleen versleuteld.') : 'Alleen bereikbaar op deze computer.', fix: 'Zet onversleuteld HTTP uit bij Instellingen.' },
      { id: 'policy', name: 'Vaste toestemmingen', ok: !loose.length, text: loose.length ? `Altijd toegestaan: ${loose.map((p) => `${this.perms.def(p.permission).nl} (${p.scope})`).join(', ')}` : 'Riskante acties vragen altijd om toestemming.', fix: 'Trek vaste toestemmingen in die je niet nodig hebt.' },
      { id: 'servers', name: 'Servertoegang', ok: !pw.length, text: pw.length ? `Nog met wachtwoord: ${pw.map((r) => r.name).join(', ')}. Een sleutel is veiliger.` : 'Servers gebruiken sleutels, of er zijn geen servers.', fix: 'Stap over op een sleutel bij Servers.' },
      { id: 'skills', name: 'Skills', ok: !bad.length, text: bad.length ? `Let op bij: ${bad.map((x) => x.name).join(', ')}` : 'Alle actieve skills zijn gescand en draaien afgeschermd.' },
      { id: 'sessions', name: 'Apparaten', ok: !old.length, text: old.length ? `${old.length} apparaat of apparaten 60 dagen niet gebruikt.` : `${this.auth.sessions().length} actieve sessies.`, fix: 'Trek oude apparaten in.' },
      { id: 'backup', name: 'Back-up', ok: !!b && Date.now() - b.ts < 8 * 86400_000, text: b ? `Laatste: ${new Date(b.ts).toLocaleString('nl-NL')}` : 'Er is nog geen back-up.', fix: 'Maak een back-up.' }];
    return { score: Math.round((100 * items.filter((i) => i.ok).length) / items.length), items };
  }
  async close(): Promise<void> { if (this.closed) return; this.closed = true; this.maintenance.stop(); this.automation.stop(); this.servers.stop(); this.tasks.stopAll(); this.plugins.close(); this.voice.close(); await Promise.allSettled([this.browser.close(), this.local.close()]); this.db.close(); }
}
void renameSync;
