import { appendFile, appendFileSync, mkdirSync, readdirSync, unlinkSync } from 'node:fs';
import { join } from 'node:path';
import type { Bus } from './bus.ts';
import { errMsg } from './util.ts';

export type Level = 'debug' | 'info' | 'warn' | 'error';
export interface LogLine { ts: number; level: Level; scope: string; msg: string; data?: any }

const SECRET_PATTERNS: [RegExp, string][] = [
  [/\b(sk|pk|rk|freellmapi|gsk|xai|hf|ghp|gho|ghs|github_pat|glpat|AIza|xox[abprs]|n8n_api)[-_]?[A-Za-z0-9_-]{16,}/g, '$1-***'],
  [/(Bearer\s+)[A-Za-z0-9._~+/=-]{12,}/gi, '$1***'],
  [/\beyJ[A-Za-z0-9_-]{10,}\.[A-Za-z0-9_-]{10,}\.[A-Za-z0-9_-]{5,}/g, '***jwt***'],
  [/-----BEGIN [A-Z ]*PRIVATE KEY-----[\s\S]*?(-----END [A-Z ]*PRIVATE KEY-----|$)/g, '***private key***'],
  [/((?:password|passwd|wachtwoord|secret|api[_-]?key|token)["']?\s*[:=]\s*["']?)([^\s"',;]{4,})/gi, '$1***'],
];

/** Masks keys, tokens and passwords before text reaches logs, memory or a model. */
export function redact(s: string): string {
  for (const [re, to] of SECRET_PATTERNS) s = s.replace(re, to);
  return s;
}
export const looksSecret = (s: string): boolean => redact(s) !== s;

export class Logger {
  readonly ring: LogLine[] = [];
  private dir: string | null;
  private bus: Bus;
  private quiet: boolean;

  constructor(dir: string | null, bus: Bus, quiet = false) {
    this.dir = dir; this.bus = bus; this.quiet = quiet;
    if (dir) { mkdirSync(dir, { recursive: true }); this.prune(); }
  }

  write(level: Level, scope: string, msg: string, data?: unknown): void {
    const line: LogLine = { ts: Date.now(), level, scope, msg: redact(msg) };
    if (data !== undefined) { try { line.data = JSON.parse(redact(JSON.stringify(data instanceof Error ? { error: errMsg(data) } : data))); } catch { /* not serialisable */ } }
    this.ring.push(line);
    if (this.ring.length > 3000) this.ring.splice(0, 500);
    if (!this.quiet && level !== 'debug') {
      const t = new Date(line.ts).toISOString().slice(11, 19);
      (level === 'error' ? console.error : console.log)(`${t} ${level.toUpperCase().padEnd(5)} [${scope}] ${line.msg}${data instanceof Error ? `: ${redact(data.stack ?? data.message)}` : ''}`);
    }
    // An error may be the last thing this process does, so it is written at once.
    if (this.dir && level === 'error') { try { appendFileSync(join(this.dir, `jarvis-${new Date(line.ts).toISOString().slice(0, 10)}.log`), JSON.stringify(line) + '\n'); } catch { /* disk full */ } } else if (this.dir) appendFile(join(this.dir, `jarvis-${new Date(line.ts).toISOString().slice(0, 10)}.log`), JSON.stringify(line) + '\n', () => { /* disk full must not stop JARVIS */ });
    if (level !== 'debug') this.bus.emit('log', line);
  }

  scope(scope: string) {
    return {
      debug: (m: string, d?: unknown) => this.write('debug', scope, m, d),
      info: (m: string, d?: unknown) => this.write('info', scope, m, d),
      warn: (m: string, d?: unknown) => this.write('warn', scope, m, d),
      error: (m: string, d?: unknown) => this.write('error', scope, m, d),
    };
  }

  private prune(keepDays = 14): void {
    const files = readdirSync(this.dir!).filter((f) => /^jarvis-\d{4}-\d\d-\d\d\.log$/.test(f)).sort();
    for (const f of files.slice(0, Math.max(0, files.length - keepDays))) { try { unlinkSync(join(this.dir!, f)); } catch { /* in use */ } }
  }
}
export type Log = ReturnType<Logger['scope']>;
