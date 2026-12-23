import type { Db } from './db.ts';
import type { Bus } from './bus.ts';
import { HttpError } from './http.ts';
import { errMsg, id, parseJson } from './util.ts';

export interface TaskHandle { id: string; signal: AbortSignal; step(text: string, state?: 'bezig' | 'klaar' | 'mislukt'): void; progress(p: number): void }
/** Long-running work that the user can follow and cancel. */
export class Tasks {
  private db: Db; private bus: Bus; private live = new Map<string, AbortController>();
  constructor(db: Db, bus: Bus) { this.db = db; this.bus = bus; db.run("UPDATE tasks SET status='onderbroken', error='JARVIS is opnieuw gestart.' WHERE status='bezig'"); }
  private view = (r: any) => ({ ...r, steps: parseJson(r.steps, []), result: parseJson(r.result, r.result) });
  list(o: { status?: string; kind?: string; limit?: number } = {}): any[] { return this.db.all(`SELECT * FROM tasks WHERE (?='' OR status=?) AND (?='' OR kind=?) ORDER BY ts DESC LIMIT ?`, o.status ?? '', o.status ?? '', o.kind ?? '', o.kind ?? '', Math.min(300, o.limit ?? 60)).map(this.view); }
  get(tid: string): any { const r = this.db.get('SELECT * FROM tasks WHERE id=?', tid); if (!r) throw new HttpError(404, 'Taak niet gevonden.'); return this.view(r); }
  /** Starts work and returns its id at once; `done` settles when the work is over. */
  start<T>(o: { title: string; kind: string; agent?: string; parent?: string; ref?: string; signal?: AbortSignal }, fn: (h: TaskHandle) => Promise<T>): { id: string; done: Promise<T> } {
    const tid = id('tsk'), ac = new AbortController(), t = Date.now(), steps: { t: number; text: string; state: string }[] = []; this.live.set(tid, ac); const fwd = (): void => ac.abort(); o.signal?.addEventListener('abort', fwd, { once: true });
    this.db.run('INSERT INTO tasks(id,ts,updated_at,title,kind,status,progress,parent,agent,steps,ref) VALUES(?,?,?,?,?,?,0,?,?,?,?)', tid, t, t, o.title.slice(0, 200), o.kind, 'bezig', o.parent ?? null, o.agent ?? null, '[]', o.ref ?? null);
    const push = (p: Record<string, any>): void => { const k = Object.keys(p); this.db.run(`UPDATE tasks SET updated_at=?, ${k.map((x) => `${x}=?`).join(', ')} WHERE id=?`, Date.now(), ...k.map((x) => p[x]), tid); this.bus.emit('task.update', this.get(tid)); };
    const h: TaskHandle = { id: tid, signal: ac.signal, progress: (p) => push({ progress: Math.max(0, Math.min(1, p)) }), step: (text, state = 'bezig') => { const last = steps.at(-1); if (last?.state === 'bezig' && (state !== 'bezig' || last.text !== text)) last.state = state === 'mislukt' ? 'mislukt' : 'klaar'; if (last?.text !== text) steps.push({ t: Date.now(), text: text.slice(0, 400), state }); if (steps.length > 200) steps.splice(0, 50); push({ steps: JSON.stringify(steps) }); } };
    this.bus.emit('task.update', this.get(tid));
    const done = (async () => {
      try { const r = await fn(h); if (ac.signal.aborted) throw new Error('Gestopt'); for (const s of steps) if (s.state === 'bezig') s.state = 'klaar'; push({ status: 'klaar', progress: 1, steps: JSON.stringify(steps), result: JSON.stringify(r ?? null).slice(0, 200_000) }); return r; } catch (e) { const l = steps.at(-1); if (l?.state === 'bezig') l.state = 'mislukt'; push({ status: ac.signal.aborted ? 'gestopt' : 'mislukt', error: errMsg(e).slice(0, 2000), steps: JSON.stringify(steps) }); throw e; } finally { this.live.delete(tid); o.signal?.removeEventListener('abort', fwd); }
    })();
    done.catch(() => undefined); return { id: tid, done };
  }
  cancel(tid: string): void { const c = this.live.get(tid); if (!c) throw new HttpError(409, 'Deze taak loopt niet meer.'); c.abort(); }
  clear(): number { return this.db.run("DELETE FROM tasks WHERE status<>'bezig'").changes; }
  prune(): void { this.db.run("DELETE FROM tasks WHERE status<>'bezig' AND ts<?", Date.now() - 60 * 86400_000); }
  get running(): number { return this.live.size; }
  stopAll(): void { for (const c of this.live.values()) c.abort(); }
}
