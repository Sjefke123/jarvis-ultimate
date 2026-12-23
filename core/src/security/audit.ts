import type { Db } from '../lib/db.ts';
import type { Bus } from '../lib/bus.ts';
import { redact } from '../lib/log.ts';
import { sha256 } from '../lib/util.ts';

export interface AuditRow { seq: number; ts: number; actor: string; action: string; target: string; detail: string; result: string; prev: string; hash: string }

/** Append-only log in which every row contains the hash of the previous one, so later changes are detectable. */
export class Audit {
  private db: Db; private bus: Bus;
  constructor(db: Db, bus: Bus) { this.db = db; this.bus = bus; }

  add(actor: string, action: string, target = '', result = 'ok', detail: unknown = ''): void {
    const d = redact(typeof detail === 'string' ? detail : JSON.stringify(detail)).slice(0, 4000);
    const t = redact(target).slice(0, 1000), ts = Date.now();
    this.db.tx(() => {
      const prev = this.db.get<{ hash: string }>('SELECT hash FROM audit ORDER BY seq DESC LIMIT 1')?.hash ?? 'genesis';
      this.db.run('INSERT INTO audit(ts,actor,action,target,detail,result,prev,hash) VALUES(?,?,?,?,?,?,?,?)', ts, actor, action, t, d, result, prev, this.hash(prev, ts, actor, action, t, d, result));
    });
    this.bus.emit('audit', { ts, actor, action, target: t, result });
  }
  private hash(...parts: (string | number)[]): string { return sha256(JSON.stringify(parts)); }

  list(limit = 200, before = Number.MAX_SAFE_INTEGER, q = ''): AuditRow[] {
    const like = `%${q}%`;
    return this.db.all<AuditRow>('SELECT * FROM audit WHERE seq < ? AND (actor LIKE ? OR action LIKE ? OR target LIKE ? OR result LIKE ?) ORDER BY seq DESC LIMIT ?', before, like, like, like, like, limit);
  }
  verify(): { ok: boolean; rows: number; brokenAt?: number } {
    let prev: string | null = null, rows = 0;
    for (const r of this.db.all<AuditRow>('SELECT * FROM audit ORDER BY seq')) {
      if (prev !== null && r.prev !== prev) return { ok: false, rows, brokenAt: r.seq };
      if (this.hash(r.prev, r.ts, r.actor, r.action, r.target, r.detail, r.result) !== r.hash) return { ok: false, rows, brokenAt: r.seq };
      prev = r.hash; rows++;
    }
    return { ok: true, rows };
  }
}
