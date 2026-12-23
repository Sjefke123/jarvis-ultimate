import type { Db } from '../lib/db.ts';
import type { Bus } from '../lib/bus.ts';
import type { Log } from '../lib/log.ts';
import type { SettingsStore } from '../config.ts';
import type { AiRouter } from '../ai/router.ts';
import { HttpError } from '../lib/http.ts';
import { looksSecret, redact } from '../lib/log.ts';
import { errMsg, id, norm, parseJson } from '../lib/util.ts';
import { cosine, fromBlob, hashVec, toBlob, words } from './vector.ts';
import type { MemoryEngine } from './memory.ts';

export interface Step { tool: string; args: string; ok: boolean }
export interface Workflow { id: string; goal: string; agent: string; steps: Step[]; lessons: string[]; uses: number; wins: number; losses: number; enabled: number; updated_at: number }
export interface Verdict { verdict: 'goed' | 'onvolledig' | 'fout'; score: number; issues: string[]; advice: string }

/** Learns from results. It only changes its own knowledge (memory, playbooks, model scores), never code, security or settings. */
export class Learning {
  private db: Db; private bus: Bus; private log: Log; private settings: SettingsStore; private ai: AiRouter; private memory: MemoryEngine;
  constructor(db: Db, bus: Bus, log: Log, settings: SettingsStore, ai: AiRouter, memory: MemoryEngine) {
    this.db = db; this.bus = bus; this.log = log; this.settings = settings; this.ai = ai; this.memory = memory;
  }
  private get on(): boolean { return this.settings.all.learning.enabled; }

  // ---- feedback -----------------------------------------------------------------------------------------------
  feedback(messageId: string, rating: number, comment = ''): void {
    const m = this.db.get('SELECT * FROM messages WHERE id=?', messageId); if (!m) throw new HttpError(404, 'Bericht niet gevonden.');
    if (![1, -1, 0].includes(rating)) throw new HttpError(400, 'Beoordeling moet 1, 0 of -1 zijn.');
    const meta = parseJson<any>(m.meta, {}), prev = this.db.get('SELECT rating FROM feedback WHERE message_id=?', messageId)?.rating ?? 0;
    this.db.run('DELETE FROM feedback WHERE message_id=?', messageId);
    if (rating) this.db.run('INSERT INTO feedback(id,ts,message_id,rating,comment,kind,provider,model,agent) VALUES(?,?,?,?,?,?,?,?,?)', id('fb'), Date.now(), messageId, rating, comment.slice(0, 1000), meta.kind ?? null, meta.provider ?? null, meta.model ?? null, meta.agent ?? null);
    if (meta.provider && meta.model && this.on && rating !== prev) this.ai.vote(meta.provider, meta.model, meta.kind ?? 'chat', rating - prev);
    if (meta.workflow && rating !== prev) this.db.run(`UPDATE workflows SET ${rating > 0 ? 'wins=wins+1' : 'losses=losses+1'}, enabled=CASE WHEN losses-wins>=2 THEN 0 ELSE enabled END WHERE id=?`, meta.workflow);
    if (rating < 0 && comment.length > 8 && this.on) { try { this.memory.add({ text: `Let op bij antwoorden: ${comment}`, kind: 'preference', importance: 0.7, source: 'feedback' }, 'jarvis'); } catch { /* not storable */ } }
    this.bus.emit('learning.feedback', { messageId, rating });
  }

  // ---- recurring commands ---------------------------------------------------------------------------------------
  commandSeen(text: string): void {
    if (!this.on || text.length < 4 || text.length > 200 || looksSecret(text)) return;
    const n = norm(text), hour = new Date().getHours(), day = new Date().toISOString().slice(0, 10), cur = this.db.get('SELECT * FROM commands WHERE norm=?', n);
    const seen: { h: number; d: string }[] = [...parseJson<any[]>(cur?.hours, []), { h: hour, d: day }].slice(-40);
    this.db.run('INSERT INTO commands(norm,sample,count,last_ts,hours) VALUES(?,?,1,?,?) ON CONFLICT(norm) DO UPDATE SET count=count+1, last_ts=excluded.last_ts, hours=excluded.hours, sample=excluded.sample', n, text, Date.now(), JSON.stringify(seen));
    if (!this.settings.all.learning.suggest || words(text).length < 1) return;
    const days = new Set(seen.map((s) => s.d)), near = seen.filter((s) => Math.abs(s.h - hour) <= 1), nearDays = new Set(near.map((s) => s.d));
    if (nearDays.size >= 3) this.suggest('automation', `Dagelijks doen: “${text}”`, { command: text, cron: `0 ${hour} * * *`, why: `Je vroeg dit op ${nearDays.size} dagen rond ${hour}:00.` }, `auto:${n}`);
    else if ((cur?.count ?? 0) + 1 >= 5 && days.size >= 2) this.suggest('quick', `Snelknop maken voor “${text}”`, { command: text, why: `Je hebt dit ${(cur?.count ?? 0) + 1} keer gevraagd.` }, `quick:${n}`);
  }
  topCommands(limit = 8): { sample: string; count: number }[] { return this.db.all('SELECT sample, count FROM commands WHERE count>=2 ORDER BY count DESC, last_ts DESC LIMIT ?', limit); }

  // ---- playbooks ------------------------------------------------------------------------------------------------
  private row = (w: any): Workflow => ({ ...w, steps: parseJson(w.steps, []), lessons: parseJson(w.lessons, []), vec: undefined });
  workflows(): Workflow[] { return this.db.all('SELECT * FROM workflows ORDER BY updated_at DESC LIMIT 300').map(this.row); }
  setWorkflow(wid: string, enabled: boolean): void { this.db.run('UPDATE workflows SET enabled=? WHERE id=?', enabled ? 1 : 0, wid); }
  removeWorkflow(wid: string): void { this.db.run('DELETE FROM workflows WHERE id=?', wid); }

  /** Best earlier approach for a similar goal, if it proved itself. */
  playbook(goal: string): Workflow | null {
    if (!this.on) return null;
    const v = hashVec(goal), hit = this.db.all('SELECT * FROM workflows WHERE enabled=1').map((w) => ({ w, s: cosine(v, fromBlob(w.vec)) })).filter((x) => x.s > 0.62).sort((a, b) => b.s * (1 + b.w.wins * 0.05 - b.w.losses * 0.1) - a.s * (1 + a.w.wins * 0.05 - a.w.losses * 0.1))[0];
    return hit ? this.row(hit.w) : null;
  }
  recordRun(goal: string, agent: string, steps: Step[], ok: boolean, lessons: string[], usedId?: string): string | null {
    if (!this.on || steps.length < 2 || looksSecret(goal)) return null;
    if (usedId) this.db.run(`UPDATE workflows SET uses=uses+1, ${ok ? 'wins=wins+1' : 'losses=losses+1'}, updated_at=? WHERE id=?`, Date.now(), usedId);
    if (!ok) return usedId ?? null;
    const clean = steps.filter((s) => s.ok).map((s) => ({ ...s, args: redact(s.args).slice(0, 300) })).slice(0, 20), v = hashVec(goal);
    if (clean.length < 2) return usedId ?? null;
    const same = this.db.all('SELECT id,vec,steps,lessons FROM workflows').find((w) => cosine(v, fromBlob(w.vec)) > 0.88);
    if (same) {
      // A shorter route to the same goal replaces the old one.
      const better = clean.length <= parseJson<Step[]>(same.steps, []).length, all = [...new Set([...parseJson<string[]>(same.lessons, []), ...lessons])].slice(-6);
      this.db.run('UPDATE workflows SET steps=?, lessons=?, updated_at=?, wins=wins+? WHERE id=?', better ? JSON.stringify(clean) : same.steps, JSON.stringify(all), Date.now(), same.id === usedId ? 0 : 1, same.id);
      return same.id;
    }
    const wid = id('wf');
    this.db.run('INSERT INTO workflows(id,goal,agent,steps,lessons,uses,wins,losses,created_at,updated_at,vec) VALUES(?,?,?,?,?,1,1,0,?,?,?)', wid, redact(goal).slice(0, 500), agent, JSON.stringify(clean), JSON.stringify(lessons.slice(0, 6)), Date.now(), Date.now(), toBlob(v));
    this.bus.emit('learning.workflow', { id: wid, goal });
    return wid;
  }

  // ---- errors ---------------------------------------------------------------------------------------------------
  signature(scope: string, msg: string): string { return `${scope}: ${norm(redact(msg).replace(/https?:\/\/\S+/g, 'url').replace(/["'`][^"'`]{1,80}["'`]/g, 'x').replace(/\b[0-9a-f]{8,}\b/gi, 'x').replace(/\d+/g, '0')).slice(0, 160)}`; }
  errorSeen(scope: string, msg: string): string | null {
    const sig = this.signature(scope, msg), ts = Date.now();
    this.db.run("INSERT INTO error_patterns(signature,sample,scope,count,first_seen,last_seen) VALUES(?,?,?,1,?,?) ON CONFLICT(signature) DO UPDATE SET count=count+1, last_seen=excluded.last_seen, sample=excluded.sample, status=CASE WHEN status='opgelost' THEN 'open' ELSE status END", sig, redact(msg).slice(0, 500), scope, ts, ts);
    const r = this.db.get('SELECT * FROM error_patterns WHERE signature=?', sig);
    if (r.count === 3 && this.settings.all.learning.suggest) this.suggest('error', `Terugkerende fout bij ${scope}`, { sample: r.sample, signature: sig, why: 'Deze fout kwam 3 keer voor.' }, `err:${sig}`);
    if (r.count % 5 === 3) this.bus.emit('error.repeated', { scope, sample: r.sample, count: r.count, signature: sig });
    return r.fix ?? null;
  }
  errors(): any[] { return this.db.all('SELECT * FROM error_patterns ORDER BY last_seen DESC LIMIT 200'); }
  setFix(signature: string, fix: string): void { this.db.run("UPDATE error_patterns SET fix=?, status='opgelost' WHERE signature=?", redact(fix).slice(0, 1000), signature); }
  async explainError(signature: string): Promise<string> {
    const e = this.db.get('SELECT * FROM error_patterns WHERE signature=?', signature); if (!e) throw new HttpError(404, 'Fout niet gevonden.');
    const r = await this.ai.chat({ messages: [{ role: 'system', content: 'Leg in eenvoudig Nederlands uit wat deze foutmelding betekent, wat de waarschijnlijke oorzaak is en welke stap de gebruiker kan proberen. Maximaal 120 woorden. Zeg het als je het niet zeker weet.' }, { role: 'user', content: `Onderdeel: ${e.scope}\nAantal keer: ${e.count}\nMelding: ${e.sample}` }], maxTokens: 400, noThink: true }, { kind: 'reasoning', agent: 'debugging' });
    this.db.run('UPDATE error_patterns SET fix=? WHERE signature=?', r.text.slice(0, 1000), signature);
    return r.text;
  }

  // ---- self evaluation --------------------------------------------------------------------------------------------
  /** Compares a result with the goal. Tool facts are given to the judge so it cannot be talked into a pass. */
  async evaluate(o: { runId: string; goal: string; answer: string; steps: Step[]; attempt: number; signal?: AbortSignal }): Promise<Verdict> {
    const failed = o.steps.filter((s) => !s.ok).length;
    const v = await this.ai.json<Verdict>('Je controleert streng of een opdracht echt is uitgevoerd. Vergelijk doel, uitgevoerde stappen en antwoord. Een antwoord dat iets beweert wat niet uit de stappen blijkt, is fout. Klein stijlverschil is geen probleem.\nSchema: {"verdict":"goed|onvolledig|fout","score":0-100,"issues":["concreet probleem"],"advice":"wat er nu anders moet"}',
      `DOEL:\n${o.goal.slice(0, 2500)}\n\nSTAPPEN (${o.steps.length}, ${failed} mislukt):\n${o.steps.slice(-20).map((s) => `- ${s.tool}(${s.args.slice(0, 160)}) → ${s.ok ? 'gelukt' : 'MISLUKT'}`).join('\n') || '- geen'}\n\nANTWOORD:\n${o.answer.slice(0, 5000)}`,
      { agent: 'testing', signal: o.signal, maxTokens: 500, validate: (x) => (['goed', 'onvolledig', 'fout'].includes(x?.verdict) ? null : '"verdict" moet goed, onvolledig of fout zijn.') });
    const out: Verdict = { verdict: v.verdict, score: Math.max(0, Math.min(100, Number(v.score) || 0)), issues: (Array.isArray(v.issues) ? v.issues : []).map(String).slice(0, 6), advice: String(v.advice ?? '').slice(0, 800) };
    this.db.run('INSERT INTO evaluations(id,ts,run_id,goal,verdict,score,issues,attempts,improved) VALUES(?,?,?,?,?,?,?,?,?)', id('ev'), Date.now(), o.runId, redact(o.goal).slice(0, 500), out.verdict, out.score, JSON.stringify(out.issues), o.attempt, o.attempt > 1 && out.verdict === 'goed' ? 1 : 0);
    return out;
  }
  evaluations(limit = 50): any[] { return this.db.all('SELECT * FROM evaluations ORDER BY ts DESC LIMIT ?', limit).map((e) => ({ ...e, issues: parseJson(e.issues, []) })); }

  // ---- suggestions ------------------------------------------------------------------------------------------------
  suggest(kind: string, title: string, detail: Record<string, unknown>, dedupe: string): void {
    const r = this.db.run('INSERT INTO suggestions(id,ts,kind,title,detail,dedupe) VALUES(?,?,?,?,?,?) ON CONFLICT(dedupe) DO NOTHING', id('sug'), Date.now(), kind, title.slice(0, 200), JSON.stringify(detail), dedupe);
    if (r.changes) this.bus.emit('learning.suggestion', { kind, title });
  }
  suggestions(status = 'open'): any[] { return this.db.all('SELECT * FROM suggestions WHERE status=? ORDER BY ts DESC LIMIT 100', status).map((s) => ({ ...s, detail: parseJson(s.detail, {}) })); }
  suggestion(sid: string): any { const s = this.db.get('SELECT * FROM suggestions WHERE id=?', sid); if (!s) throw new HttpError(404, 'Suggestie niet gevonden.'); return { ...s, detail: parseJson(s.detail, {}) }; }
  resolveSuggestion(sid: string, status: 'accepted' | 'dismissed'): void { this.db.run('UPDATE suggestions SET status=? WHERE id=?', status, sid); }

  overview(): any {
    const since = Date.now() - 30 * 86400_000, n = (sql: string, ...a: any[]): number => Number(this.db.get(sql, ...a)?.n ?? 0);
    return {
      feedback: { up: n('SELECT count(*) n FROM feedback WHERE rating>0'), down: n('SELECT count(*) n FROM feedback WHERE rating<0') },
      workflows: n('SELECT count(*) n FROM workflows WHERE enabled=1'), learned: n("SELECT count(*) n FROM memories WHERE source='automatisch' AND deleted=0"),
      evaluations: { total: n('SELECT count(*) n FROM evaluations WHERE ts>?', since), good: n("SELECT count(*) n FROM evaluations WHERE verdict='goed' AND ts>?", since), improved: n('SELECT count(*) n FROM evaluations WHERE improved=1 AND ts>?', since) },
      errors: n("SELECT count(*) n FROM error_patterns WHERE status='open'"), topCommands: this.topCommands(), models: this.db.all('SELECT provider,model,kind,score,votes FROM model_stats WHERE votes>0 ORDER BY abs(score) DESC LIMIT 20'),
    };
  }
  /** Background learning after an answer; must never disturb the conversation. */
  afterTurn(user: string, assistant: string, projectId: string | null): void {
    if (!this.on) return;
    this.commandSeen(user);
    void this.memory.learnFrom(user, assistant, { projectId }).then((n) => { if (n) this.bus.emit('learning.memories', { count: n }); }).catch((e) => this.log.debug('Leren uit gesprek lukte niet', errMsg(e)));
  }
}
