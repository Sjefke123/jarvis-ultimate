import { DatabaseSync, type StatementSync, type SQLInputValue } from 'node:sqlite';
import { existsSync, mkdirSync } from 'node:fs';
import { dirname } from 'node:path';

/** One entry per schema version. Never edit an entry that has shipped: add a new one. */
const MIGRATIONS: string[] = [
  `
  CREATE TABLE settings(key TEXT PRIMARY KEY, value TEXT NOT NULL, updated_at INTEGER NOT NULL);
  CREATE TABLE secrets(name TEXT PRIMARY KEY, value TEXT NOT NULL, note TEXT, updated_at INTEGER NOT NULL);
  CREATE TABLE owner(id INTEGER PRIMARY KEY CHECK(id=1), name TEXT NOT NULL, pass_hash TEXT NOT NULL, created_at INTEGER NOT NULL);
  CREATE TABLE sessions(id TEXT PRIMARY KEY, token_hash TEXT UNIQUE NOT NULL, device_name TEXT, platform TEXT, ip TEXT, created_at INTEGER, last_seen INTEGER, expires_at INTEGER, revoked INTEGER DEFAULT 0);
  CREATE TABLE audit(seq INTEGER PRIMARY KEY AUTOINCREMENT, ts INTEGER, actor TEXT, action TEXT, target TEXT, detail TEXT, result TEXT, prev TEXT, hash TEXT);
  CREATE TABLE approvals(id TEXT PRIMARY KEY, ts INTEGER, actor TEXT, permission TEXT, title TEXT, detail TEXT, risk TEXT, status TEXT, run_id TEXT, decided_by TEXT, decided_at INTEGER);
  CREATE TABLE policies(scope TEXT, permission TEXT, effect TEXT, updated_at INTEGER, PRIMARY KEY(scope, permission));
  CREATE TABLE notifications(id TEXT PRIMARY KEY, ts INTEGER, title TEXT, body TEXT, level TEXT, source TEXT, data TEXT, read INTEGER DEFAULT 0);

  CREATE TABLE providers(id TEXT PRIMARY KEY, type TEXT, name TEXT, base_url TEXT, secret TEXT, enabled INTEGER DEFAULT 1, priority INTEGER DEFAULT 50, options TEXT, created_at INTEGER);
  CREATE TABLE model_stats(provider TEXT, model TEXT, kind TEXT, calls INTEGER DEFAULT 0, fails INTEGER DEFAULT 0, ttft REAL, tps REAL, score REAL DEFAULT 0, votes INTEGER DEFAULT 0, updated_at INTEGER, PRIMARY KEY(provider, model, kind));
  CREATE TABLE ai_calls(id INTEGER PRIMARY KEY AUTOINCREMENT, ts INTEGER, provider TEXT, model TEXT, via TEXT, kind TEXT, agent TEXT, local INTEGER, ok INTEGER, error TEXT, prompt_tokens INTEGER, completion_tokens INTEGER, ttft REAL, ms REAL, cached INTEGER DEFAULT 0);
  CREATE INDEX ai_calls_ts ON ai_calls(ts);
  CREATE TABLE ai_cache(key TEXT PRIMARY KEY, value TEXT, created_at INTEGER, hits INTEGER DEFAULT 0);

  CREATE TABLE conversations(id TEXT PRIMARY KEY, title TEXT, created_at INTEGER, updated_at INTEGER, project_id TEXT, archived INTEGER DEFAULT 0, summary TEXT, summary_upto INTEGER DEFAULT 0, origin TEXT);
  CREATE TABLE messages(id TEXT PRIMARY KEY, conv_id TEXT NOT NULL, role TEXT, content TEXT, meta TEXT, created_at INTEGER);
  CREATE INDEX messages_conv ON messages(conv_id, created_at);

  CREATE TABLE memories(rid INTEGER PRIMARY KEY, id TEXT UNIQUE NOT NULL, kind TEXT, text TEXT, tags TEXT, project_id TEXT, source TEXT, importance REAL DEFAULT 0.5, confidence REAL DEFAULT 1, created_at INTEGER, updated_at INTEGER, last_used INTEGER, uses INTEGER DEFAULT 0, valid_until INTEGER, superseded_by TEXT, deleted INTEGER DEFAULT 0, embed_model TEXT, vec BLOB);
  CREATE INDEX memories_kind ON memories(kind, deleted);
  CREATE VIRTUAL TABLE memories_fts USING fts5(text, tags, content='', contentless_delete=1, tokenize='unicode61 remove_diacritics 2');
  CREATE TABLE memory_history(id INTEGER PRIMARY KEY AUTOINCREMENT, mem_id TEXT, ts INTEGER, action TEXT, before TEXT, after TEXT, actor TEXT);

  CREATE TABLE feedback(id TEXT PRIMARY KEY, ts INTEGER, message_id TEXT, rating INTEGER, comment TEXT, kind TEXT, provider TEXT, model TEXT, agent TEXT);
  CREATE TABLE workflows(id TEXT PRIMARY KEY, goal TEXT, agent TEXT, steps TEXT, lessons TEXT, uses INTEGER DEFAULT 0, wins INTEGER DEFAULT 0, losses INTEGER DEFAULT 0, enabled INTEGER DEFAULT 1, created_at INTEGER, updated_at INTEGER, vec BLOB);
  CREATE TABLE error_patterns(signature TEXT PRIMARY KEY, sample TEXT, scope TEXT, count INTEGER, first_seen INTEGER, last_seen INTEGER, fix TEXT, status TEXT DEFAULT 'open');
  CREATE TABLE suggestions(id TEXT PRIMARY KEY, ts INTEGER, kind TEXT, title TEXT, detail TEXT, status TEXT DEFAULT 'open', dedupe TEXT UNIQUE);
  CREATE TABLE commands(norm TEXT PRIMARY KEY, sample TEXT, count INTEGER, last_ts INTEGER, hours TEXT);
  CREATE TABLE evaluations(id TEXT PRIMARY KEY, ts INTEGER, run_id TEXT, goal TEXT, verdict TEXT, score REAL, issues TEXT, attempts INTEGER, improved INTEGER);

  CREATE TABLE tasks(id TEXT PRIMARY KEY, ts INTEGER, updated_at INTEGER, title TEXT, kind TEXT, status TEXT, progress REAL DEFAULT 0, parent TEXT, agent TEXT, steps TEXT, result TEXT, error TEXT, ref TEXT);
  CREATE INDEX tasks_ts ON tasks(ts);

  CREATE TABLE skills(id TEXT PRIMARY KEY, name TEXT, version TEXT, category TEXT, status TEXT, enabled INTEGER DEFAULT 0, source TEXT, manifest TEXT, created_at INTEGER, updated_at INTEGER, calls INTEGER DEFAULT 0, fails INTEGER DEFAULT 0, total_ms REAL DEFAULT 0, last_used INTEGER, last_error TEXT, last_test TEXT, scan TEXT);
  CREATE TABLE skill_versions(skill_id TEXT, version TEXT, bundle TEXT, created_at INTEGER, note TEXT, PRIMARY KEY(skill_id, version));
  CREATE TABLE skill_kv(skill_id TEXT, k TEXT, v TEXT, PRIMARY KEY(skill_id, k));

  CREATE TABLE automations(id TEXT PRIMARY KEY, name TEXT, enabled INTEGER, trigger TEXT, conditions TEXT, actions TEXT, grants TEXT, created_by TEXT, created_at INTEGER, updated_at INTEGER, last_run INTEGER, next_run INTEGER, runs INTEGER DEFAULT 0, fails INTEGER DEFAULT 0, last_status TEXT);
  CREATE TABLE automation_runs(id TEXT PRIMARY KEY, automation_id TEXT, ts INTEGER, ms INTEGER, trigger TEXT, status TEXT, output TEXT);
  CREATE INDEX automation_runs_a ON automation_runs(automation_id, ts);

  CREATE TABLE servers(id TEXT PRIMARY KEY, name TEXT, kind TEXT, host TEXT, port INTEGER, user TEXT, auth TEXT, secret TEXT, host_key TEXT, options TEXT, enabled INTEGER DEFAULT 1, created_at INTEGER, last_seen INTEGER, last_error TEXT);
  CREATE TABLE server_metrics(server_id TEXT, ts INTEGER, cpu REAL, ram REAL, disk REAL, load REAL, rx REAL, tx REAL);
  CREATE INDEX server_metrics_i ON server_metrics(server_id, ts);
  CREATE TABLE server_alerts(id TEXT PRIMARY KEY, server_id TEXT, key TEXT, title TEXT, level TEXT, opened_at INTEGER, closed_at INTEGER, detail TEXT);

  CREATE TABLE plugins(id TEXT PRIMARY KEY, type TEXT, name TEXT, enabled INTEGER DEFAULT 0, config TEXT, created_at INTEGER, last_ok INTEGER, last_error TEXT);
  CREATE TABLE projects(id TEXT PRIMARY KEY, name TEXT, type TEXT, dir TEXT, request TEXT, spec TEXT, status TEXT, report TEXT, created_at INTEGER, updated_at INTEGER);
  CREATE TABLE devices(id TEXT PRIMARY KEY, name TEXT, platform TEXT, session_id TEXT, info TEXT, last_seen INTEGER);
  CREATE TABLE level_checks(id TEXT PRIMARY KEY, ok INTEGER, ts INTEGER, ms REAL, evidence TEXT);
  CREATE TABLE undo(id TEXT PRIMARY KEY, ts INTEGER, actor TEXT, op TEXT, path TEXT, backup TEXT, note TEXT, undone INTEGER DEFAULT 0);
  CREATE TABLE backups(id TEXT PRIMARY KEY, ts INTEGER, path TEXT, size INTEGER, kind TEXT, sha256 TEXT, note TEXT);
  CREATE TABLE benchmarks(provider TEXT, model TEXT, ts INTEGER, ttft REAL, tps REAL, detail TEXT, PRIMARY KEY(provider, model));
  `,
];

export class Db {
  readonly raw: DatabaseSync;
  readonly path: string;
  private cache = new Map<string, StatementSync>();
  private depth = 0;

  constructor(path: string) {
    this.path = path;
    if (path !== ':memory:') mkdirSync(dirname(path), { recursive: true });
    const fresh = path === ':memory:' || !existsSync(path);
    this.raw = new DatabaseSync(path);
    this.raw.exec('PRAGMA journal_mode=WAL; PRAGMA synchronous=NORMAL; PRAGMA foreign_keys=ON; PRAGMA busy_timeout=5000; PRAGMA temp_store=MEMORY;');
    this.migrate(fresh);
  }

  private migrate(fresh: boolean): void {
    const v = (this.raw.prepare('PRAGMA user_version').get() as any).user_version as number;
    if (v > MIGRATIONS.length) throw new Error(`Database is van een nieuwere JARVIS-versie (schema ${v}, bekend ${MIGRATIONS.length}). Werk JARVIS bij of zet een back-up terug.`);
    if (!fresh && v < MIGRATIONS.length && this.path !== ':memory:') this.vacuumInto(`${this.path}.voor-schema-${MIGRATIONS.length}.bak`);
    for (let i = v; i < MIGRATIONS.length; i++) this.tx(() => { this.raw.exec(MIGRATIONS[i]); this.raw.exec(`PRAGMA user_version=${i + 1}`); });
  }

  private stmt(sql: string): StatementSync {
    let s = this.cache.get(sql);
    if (!s) { s = this.raw.prepare(sql); this.cache.set(sql, s); if (this.cache.size > 400) this.cache.delete(this.cache.keys().next().value!); }
    return s;
  }
  run(sql: string, ...args: SQLInputValue[]): { changes: number; lastId: number } {
    const r = this.stmt(sql).run(...args);
    return { changes: Number(r.changes), lastId: Number(r.lastInsertRowid) };
  }
  get<T = any>(sql: string, ...args: SQLInputValue[]): T | undefined { return this.stmt(sql).get(...args) as T | undefined; }
  all<T = any>(sql: string, ...args: SQLInputValue[]): T[] { return this.stmt(sql).all(...args) as T[]; }

  tx<T>(fn: () => T): T {
    if (this.depth) return fn();
    this.raw.exec('BEGIN IMMEDIATE'); this.depth++;
    try { const r = fn(); this.raw.exec('COMMIT'); return r; } catch (e) { this.raw.exec('ROLLBACK'); throw e; } finally { this.depth--; }
  }
  /** Consistent copy of a live database. */
  vacuumInto(target: string): void { this.raw.prepare('VACUUM INTO ?').run(target); }
  integrity(): string { return (this.raw.prepare('PRAGMA integrity_check').get() as any).integrity_check; }
  get schemaVersion(): number { return MIGRATIONS.length; }
  close(): void { this.cache.clear(); this.raw.close(); }
}
