import os from 'node:os';
import { join } from 'node:path';
import type { Db } from './lib/db.ts';
import type { Bus } from './lib/bus.ts';
import { HttpError } from './lib/http.ts';
import { isObj, parseJson } from './lib/util.ts';

export const VERSION = '1.0.15';
export const REPO = process.env.JARVIS_REPO || 'Sjefke123/jarvis-ultimate';

export type BotPref = 'auto' | 'snel' | 'slim' | 'lokaal' | 'online';
export interface BotModel { prefer: BotPref; provider: string; model: string }

export const DEFAULTS = {
  general: { name: 'JARVIS', userName: '', language: 'nl' as 'nl' | 'en', persona: '', timezone: Intl.DateTimeFormat().resolvedOptions().timeZone || 'Europe/Amsterdam' },
  ai: {
    /** auto: best available; online/local: preference; local-only: nothing leaves this computer. */
    mode: 'auto' as 'auto' | 'online' | 'local' | 'local-only',
    sensitiveLocal: true, allowPaid: false, cache: true, temperature: 0.5,
    bots: {} as Record<string, BotModel>,
    /** Below this battery level a laptop stops choosing local models by itself (unless charging). */
    batteryMin: 35,
  },
  local: { extraDirs: [] as string[], ctx: 8192, idleMinutes: 10, threads: 0, maxLoaded: 1, gpu: 'auto' as 'auto' | 'off', enginePath: '' },
  memory: { autoLearn: true, embed: 'auto' as 'auto' | 'off' | 'online', staleDays: 180, shortTermHours: 48, recall: 6 },
  learning: { enabled: true, selfEvaluate: true, suggest: true, maxRetries: 1 },
  agents: { maxSteps: 14, maxDelegations: 6, maxParallel: 3, tokenBudget: 120_000 },
  files: { workspace: join(os.homedir(), 'JARVIS'), roots: [os.homedir()] as string[], backupBeforeChange: true, maxReadKb: 400 },
  network: { host: '127.0.0.1', port: 7700, allowPlainLan: false, allowedHosts: [] as string[] },
  voice: { enabled: true, wakeWord: false, wakeConsent: false, language: 'auto' as 'auto' | 'nl' | 'en' | 'de' | 'fr' | 'es', stt: 'auto' as 'auto' | 'offline' | 'online' | 'browser', tts: 'auto' as 'auto' | 'offline' | 'online' | 'browser', voice: '', speed: 1, volume: 1, handsfree: false, speakReplies: true, bargeIn: true, wakeSensitivity: 0.5, sttPack: '' },
  automation: { enabled: true, quietFrom: '', quietTo: '' },
  server: { pollSeconds: 60, cpu: 90, ram: 90, disk: 85, diskCritical: 95, notify: true },
  maintenance: { autoBackup: true, backupHour: 4, keepBackups: 14, updateCheck: true, healthMinutes: 30 },
  marketplace: { sources: [`https://raw.githubusercontent.com/${REPO}/main/marketplace/index.json`, `https://raw.githubusercontent.com/${REPO}/main/marketplace/community.json`] as string[] },
  ui: { accent: '#10b981', motion: 'subtle' as 'subtle' | 'off' | 'full', density: 'normal' as 'normal' | 'compact', hidden: [] as string[], order: [] as string[], widgets: ['status', 'tasks', 'server', 'suggestions', 'quick', 'level'] as string[] },
};
export type Settings = typeof DEFAULTS;

const clone = <T,>(v: T): T => structuredClone(v);
const ENUMS: Record<string, string[]> = {
  'general.language': ['nl', 'en'], 'ai.mode': ['auto', 'online', 'local', 'local-only'], 'local.gpu': ['auto', 'off'], 'memory.embed': ['auto', 'off', 'online'], 'voice.language': ['auto', 'nl', 'en', 'de', 'fr', 'es'],
  'voice.stt': ['auto', 'offline', 'online', 'browser'], 'voice.tts': ['auto', 'offline', 'online', 'browser'], 'ui.motion': ['subtle', 'off', 'full'], 'ui.density': ['normal', 'compact'],
};
const RANGES: Record<string, [number, number]> = {
  'ai.temperature': [0, 1.5], 'ai.batteryMin': [0, 100], 'local.ctx': [1024, 262144], 'local.idleMinutes': [0, 1440], 'local.threads': [0, 256], 'local.maxLoaded': [1, 8], 'memory.staleDays': [7, 3650], 'memory.shortTermHours': [1, 720], 'memory.recall': [0, 20],
  'learning.maxRetries': [0, 3], 'agents.maxSteps': [2, 40], 'agents.maxDelegations': [0, 20], 'agents.maxParallel': [1, 8], 'agents.tokenBudget': [5000, 2_000_000], 'files.maxReadKb': [10, 5000], 'network.port': [1, 65535], 'voice.speed': [0.5, 2], 'voice.volume': [0, 1], 'voice.wakeSensitivity': [0, 1],
  'server.pollSeconds': [15, 3600], 'server.cpu': [10, 100], 'server.ram': [10, 100], 'server.disk': [10, 100], 'server.diskCritical': [10, 100], 'maintenance.backupHour': [0, 23], 'maintenance.keepBackups': [1, 365], 'maintenance.healthMinutes': [5, 1440],
};

/** Typed settings in the database. Unknown keys, wrong types and values out of range are refused. */
export class SettingsStore {
  private cur: Settings; private db: Db; private bus: Bus;
  constructor(db: Db, bus: Bus) {
    this.db = db; this.bus = bus; this.cur = clone(DEFAULTS);
    for (const r of db.all<{ key: string; value: string }>('SELECT key, value FROM settings')) {
      const [s, k] = r.key.split('.') as [keyof Settings, string];
      if (s in this.cur && k in (this.cur as any)[s]) { try { (this.cur as any)[s][k] = this.check(s, k, parseJson(r.value, undefined)); } catch { /* keep the default for an old invalid value */ } }
    }
  }
  get all(): Settings { return this.cur; }

  private check(s: string, k: string, v: unknown): unknown {
    const d = (DEFAULTS as any)[s]?.[k], name = `${s}.${k}`;
    if (d === undefined) throw new HttpError(400, `Onbekende instelling: ${name}`);
    if (Array.isArray(d)) { if (!Array.isArray(v) || !v.every((x) => typeof x === 'string')) throw new HttpError(400, `${name} moet een lijst met tekst zijn.`); return v.map((x) => x.slice(0, 1000)).slice(0, 100); }
    if (isObj(d)) { if (!isObj(v)) throw new HttpError(400, `${name} moet een object zijn.`); return v; }
    if (typeof v !== typeof d || (typeof v === 'number' && !Number.isFinite(v))) throw new HttpError(400, `${name} heeft het verkeerde type.`);
    if (ENUMS[name] && !ENUMS[name].includes(v as string)) throw new HttpError(400, `${name} moet een van deze zijn: ${ENUMS[name].join(', ')}.`);
    if (RANGES[name] && ((v as number) < RANGES[name][0] || (v as number) > RANGES[name][1])) throw new HttpError(400, `${name} moet tussen ${RANGES[name][0]} en ${RANGES[name][1]} liggen.`);
    return typeof v === 'string' ? v.slice(0, 4000) : v;
  }

  /** Applies a partial update such as `{ ai: { mode: 'local' } }`; all or nothing. */
  patch(p: Record<string, Record<string, unknown>>): Settings {
    const next: [string, string, unknown][] = [];
    for (const [s, part] of Object.entries(p)) {
      if (!(s in DEFAULTS) || !isObj(part)) throw new HttpError(400, `Onbekende groep instellingen: ${s}`);
      for (const [k, v] of Object.entries(part)) next.push([s, k, this.check(s, k, v)]);
    }
    this.db.tx(() => { for (const [s, k, v] of next) { (this.cur as any)[s][k] = v; this.db.run('INSERT INTO settings(key,value,updated_at) VALUES(?,?,?) ON CONFLICT(key) DO UPDATE SET value=excluded.value, updated_at=excluded.updated_at', `${s}.${k}`, JSON.stringify(v), Date.now()); } });
    this.bus.emit('settings.changed', { keys: next.map(([s, k]) => `${s}.${k}`) });
    return this.cur;
  }
  /** Internal key/value state that is not a user setting. */
  state<T>(key: string, fallback: T): T { return parseJson(this.db.get<{ value: string }>('SELECT value FROM settings WHERE key=?', '_' + key)?.value, fallback); }
  setState(key: string, v: unknown): void { this.db.run('INSERT INTO settings(key,value,updated_at) VALUES(?,?,?) ON CONFLICT(key) DO UPDATE SET value=excluded.value, updated_at=excluded.updated_at', '_' + key, JSON.stringify(v), Date.now()); }
}
