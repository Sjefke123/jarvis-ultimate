import type { Db } from '../lib/db.ts';
import type { Bus } from '../lib/bus.ts';
import type { Log } from '../lib/log.ts';
import type { SettingsStore } from '../config.ts';
import type { AiRouter } from '../ai/router.ts';
import { HttpError } from '../lib/http.ts';
import { looksSecret } from '../lib/log.ts';
import { clamp, errMsg, id, norm } from '../lib/util.ts';
import { cosine, fromBlob, hashVec, stem, toBlob, unit, words } from './vector.ts';

export const KINDS = ['short', 'long', 'project', 'context', 'skill', 'preference'] as const;
export type MemKind = (typeof KINDS)[number];
export interface Memory { rid: number; id: string; kind: MemKind; text: string; tags: string; project_id: string | null; source: string; importance: number; confidence: number; created_at: number; updated_at: number; last_used: number | null; uses: number; valid_until: number | null; superseded_by: string | null; deleted: number; embed_model: string | null; vec: Uint8Array | null }
export interface NewMemory { kind?: MemKind; text: string; tags?: string[]; projectId?: string | null; source?: string; importance?: number; confidence?: number; validUntil?: number | null; /** What the fact is about; a newer fact about the same thing replaces the old one. */ slot?: string }
export type MemoryView = Omit<Memory, 'vec' | 'rid'> & { stale: boolean; score?: number };

const DAY = 86400_000;

export class MemoryEngine {
  private db: Db; private bus: Bus; private log: Log; private settings: SettingsStore; private ai: AiRouter;
  private embedding = false;
  constructor(db: Db, bus: Bus, log: Log, settings: SettingsStore, ai: AiRouter) { this.db = db; this.bus = bus; this.log = log; this.settings = settings; this.ai = ai; }

  private view(m: Memory, score?: number): MemoryView { const { vec: _v, rid: _r, ...rest } = m; return { ...rest, stale: this.isStale(m), ...(score === undefined ? {} : { score }) }; }
  isStale(m: Pick<Memory, 'valid_until' | 'last_used' | 'updated_at' | 'kind' | 'superseded_by'>): boolean {
    const t = Date.now();
    if (m.superseded_by || (m.valid_until && m.valid_until < t)) return true;
    return m.kind !== 'preference' && m.kind !== 'skill' && t - Math.max(m.last_used ?? 0, m.updated_at) > this.settings.all.memory.staleDays * DAY;
  }
  private history(memId: string, action: string, before: string | null, after: string | null, actor: string): void { this.db.run('INSERT INTO memory_history(mem_id,ts,action,before,after,actor) VALUES(?,?,?,?,?,?)', memId, Date.now(), action, before, after, actor); }
  private index(rid: number, text: string, tags: string): void { this.db.run('DELETE FROM memories_fts WHERE rowid=?', rid); this.db.run('INSERT INTO memories_fts(rowid,text,tags) VALUES(?,?,?)', rid, words(text).concat(words(text).map(stem)).join(' '), tags); }

  /** Stores a fact. Duplicates are merged, and a newer fact about the same subject replaces the older one. */
  add(m: NewMemory, actor = 'user'): { id: string; action: 'nieuw' | 'samengevoegd' | 'vervangen' } {
    const text = m.text.replace(/\s+/g, ' ').trim().slice(0, 4000);
    if (text.length < 3) throw new HttpError(400, 'Deze herinnering is te kort.');
    if (looksSecret(text)) throw new HttpError(400, 'Dit lijkt een wachtwoord of sleutel. Die bewaart JARVIS nooit in het geheugen; zet hem in de kluis bij Beveiliging.', 'secret');
    const kind = m.kind ?? 'long';
    if (!KINDS.includes(kind)) throw new HttpError(400, `Kies een soort: ${KINDS.join(', ')}.`);
    const slot = m.slot ? norm(m.slot).slice(0, 80) : '', tags = [...new Set([...(m.tags ?? []).map((t) => norm(t)).filter(Boolean), ...(slot ? [`slot:${slot}`] : [])])].slice(0, 12).join(','), ts = Date.now();
    const vec = hashVec(text), project = m.projectId ?? null;
    return this.db.tx(() => {
      const near = this.db.all<Memory>('SELECT * FROM memories WHERE deleted=0 AND superseded_by IS NULL AND kind=? AND project_id IS ?', kind, project);
      const same = near.find((x) => norm(x.text) === norm(text)) ?? (slot ? undefined : near.find((x) => !x.tags.includes('slot:') && cosine(hashVec(x.text), vec) > 0.93));
      if (same) {
        this.db.run('UPDATE memories SET updated_at=?, confidence=min(1,confidence+0.1), importance=max(importance,?), valid_until=? WHERE id=?', ts, m.importance ?? 0.5, m.validUntil ?? same.valid_until, same.id);
        return { id: same.id, action: 'samengevoegd' as const };
      }
      const mid = id('mem'), until = m.validUntil ?? (kind === 'short' ? ts + this.settings.all.memory.shortTermHours * 3600_000 : null);
      const r = this.db.run('INSERT INTO memories(id,kind,text,tags,project_id,source,importance,confidence,created_at,updated_at,valid_until,embed_model,vec) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)', mid, kind, text, tags, project, m.source ?? actor, clamp(m.importance ?? 0.5, 0, 1), clamp(m.confidence ?? 1, 0, 1), ts, ts, until, 'local', toBlob(vec));
      this.index(r.lastId, text, tags);
      this.history(mid, 'nieuw', null, text, actor);
      const old = slot ? near.find((x) => x.tags.split(',').includes(`slot:${slot}`)) : undefined;
      if (old) { this.db.run('UPDATE memories SET superseded_by=?, updated_at=? WHERE id=?', mid, ts, old.id); this.history(old.id, 'vervangen', old.text, text, actor); }
      this.bus.emit('memory.changed', { id: mid, action: old ? 'vervangen' : 'nieuw', kind, text });
      void this.embedPending();
      return { id: mid, action: old ? 'vervangen' as const : 'nieuw' as const };
    });
  }

  get(mid: string): MemoryView { const m = this.db.get<Memory>('SELECT * FROM memories WHERE id=?', mid); if (!m) throw new HttpError(404, 'Herinnering niet gevonden.'); return this.view(m); }
  historyOf(mid: string): any[] { return this.db.all('SELECT ts,action,before,after,actor FROM memory_history WHERE mem_id=? ORDER BY id DESC', mid); }

  update(mid: string, p: { text?: string; kind?: MemKind; tags?: string[]; importance?: number; validUntil?: number | null }, actor = 'user'): MemoryView {
    const m = this.db.get<Memory>('SELECT * FROM memories WHERE id=?', mid);
    if (!m) throw new HttpError(404, 'Herinnering niet gevonden.');
    const text = p.text?.trim() ?? m.text;
    if (text.length < 3) throw new HttpError(400, 'Deze herinnering is te kort.');
    if (looksSecret(text)) throw new HttpError(400, 'Dit lijkt een wachtwoord of sleutel. Zet hem in de kluis bij Beveiliging.', 'secret');
    if (p.kind && !KINDS.includes(p.kind)) throw new HttpError(400, 'Onbekend soort geheugen.');
    const tags = p.tags ? [...new Set(p.tags.map((t) => (t.startsWith('slot:') ? t : norm(t))).filter(Boolean))].join(',') : m.tags;
    this.db.tx(() => {
      this.db.run('UPDATE memories SET text=?, kind=?, tags=?, importance=?, valid_until=?, updated_at=?, superseded_by=NULL, embed_model=?, vec=? WHERE id=?', text, p.kind ?? m.kind, tags, clamp(p.importance ?? m.importance, 0, 1), p.validUntil === undefined ? m.valid_until : p.validUntil, Date.now(), 'local', toBlob(hashVec(text)), mid);
      this.index(m.rid, text, tags); this.history(mid, 'gewijzigd', m.text, text, actor);
    });
    this.bus.emit('memory.changed', { id: mid, action: 'gewijzigd', kind: p.kind ?? m.kind, text }); void this.embedPending();
    return this.get(mid);
  }
  remove(mid: string, actor = 'user'): void {
    const m = this.db.get<Memory>('SELECT * FROM memories WHERE id=? AND deleted=0', mid);
    if (!m) throw new HttpError(404, 'Herinnering niet gevonden.');
    this.db.tx(() => { this.db.run('UPDATE memories SET deleted=1, updated_at=? WHERE id=?', Date.now(), mid); this.db.run('DELETE FROM memories_fts WHERE rowid=?', m.rid); this.history(mid, 'verwijderd', m.text, null, actor); });
    this.bus.emit('memory.changed', { id: mid, action: 'verwijderd' });
  }
  restore(mid: string): MemoryView {
    const m = this.db.get<Memory>('SELECT * FROM memories WHERE id=?', mid); if (!m) throw new HttpError(404, 'Herinnering niet gevonden.');
    this.db.tx(() => { this.db.run('UPDATE memories SET deleted=0, superseded_by=NULL, valid_until=NULL, updated_at=? WHERE id=?', Date.now(), mid); this.index(m.rid, m.text, m.tags); this.history(mid, 'teruggezet', null, m.text, 'user'); });
    this.bus.emit('memory.changed', { id: mid, action: 'teruggezet' }); return this.get(mid);
  }

  list(o: { kind?: string; projectId?: string; state?: 'actief' | 'verouderd' | 'verwijderd'; limit?: number; offset?: number } = {}): MemoryView[] {
    const w = ['1=1'], a: any[] = [];
    if (o.kind) { w.push('kind=?'); a.push(o.kind); } if (o.projectId) { w.push('project_id=?'); a.push(o.projectId); }
    w.push(o.state === 'verwijderd' ? 'deleted=1' : 'deleted=0'); if (!o.state || o.state === 'actief') w.push('superseded_by IS NULL');
    const rows = this.db.all<Memory>(`SELECT * FROM memories WHERE ${w.join(' AND ')} ORDER BY updated_at DESC LIMIT ? OFFSET ?`, ...a, o.limit ?? 500, o.offset ?? 0).map((m) => this.view(m));
    return o.state === 'verouderd' ? rows.filter((m) => m.stale) : rows;
  }
  counts(): Record<string, number> { const o: Record<string, number> = Object.fromEntries(KINDS.map((k) => [k, 0])); for (const r of this.db.all('SELECT kind, count(*) n FROM memories WHERE deleted=0 AND superseded_by IS NULL GROUP BY kind')) o[r.kind] = r.n; return o; }

  /** Keyword search and vector search combined by rank, then weighted by importance and freshness. */
  async search(q: string, o: { limit?: number; kinds?: string[]; projectId?: string | null; strict?: boolean } = {}): Promise<MemoryView[]> {
    const toks = [...new Set(words(q).flatMap((w) => [w, stem(w)]))].slice(0, 24);
    if (!toks.length) return [];
    const rows = this.db.all<Memory>('SELECT * FROM memories WHERE deleted=0 AND superseded_by IS NULL AND (valid_until IS NULL OR valid_until>?)', Date.now()).filter((m) => (!o.kinds || o.kinds.includes(m.kind)) && (o.projectId === undefined || !m.project_id || m.project_id === o.projectId));
    const byRid = new Map(rows.map((m) => [m.rid, m]));
    const fts = this.db.all<{ rowid: number; r: number }>('SELECT rowid, bm25(memories_fts, 1.0, 0.6) r FROM memories_fts WHERE memories_fts MATCH ? ORDER BY r LIMIT 80', toks.map((t) => `"${t}"*`).join(' OR ')).filter((r) => byRid.has(Number(r.rowid)));
    const local = hashVec(q);
    let modelVec: Float32Array | null = null, modelId = '';
    if (rows.some((r) => r.embed_model !== 'local')) { const e = await this.ai.embedder(); if (e) { try { modelVec = unit((await e.embed([q]))[0]); modelId = e.id; } catch (err) { this.log.debug('Zoeken op betekenis lukt even niet', errMsg(err)); } } }
    const sims = rows.map((m) => ({ m, sim: m.vec ? (m.embed_model === 'local' ? cosine(local, fromBlob(m.vec)) : modelVec && m.embed_model === modelId ? (cosine(modelVec, fromBlob(m.vec)) - 0.25) * 1.3 : cosine(local, hashVec(m.text))) : 0 })).sort((a, b) => b.sim - a.sim);
    const score = new Map<number, number>(), hits = new Map<number, number>();
    fts.forEach((r, i) => { const m = byRid.get(Number(r.rowid))!, mine = new Set(words(m.text + ' ' + m.tags).map(stem)), n = [...new Set(words(q).map(stem))].filter((t) => mine.has(t)).length; hits.set(m.rid, n); score.set(m.rid, 1 / (30 + i)); });
    sims.slice(0, 80).forEach((s, i) => { if (s.sim > 0.12) score.set(s.m.rid, (score.get(s.m.rid) ?? 0) + 1 / (30 + i)); });
    const simOf = new Map(sims.map((s) => [s.m.rid, s.sim])), t = Date.now();
    return [...score].map(([rid, s]) => {
      const m = byRid.get(rid)!, age = (t - Math.max(m.updated_at, m.last_used ?? 0)) / DAY;
      return { m, rel: Math.max(simOf.get(rid) ?? 0, Math.min(0.6, (hits.get(rid) ?? 0) * 0.17)), s: s * (0.75 + m.importance * 0.5) * (0.85 + 0.15 * Math.exp(-age / 60)) * (this.isStale(m) ? 0.6 : 1) };
    }).filter((x) => x.rel >= (o.strict ? 0.24 : 0.12)).sort((a, b) => b.s * (0.4 + b.rel) - a.s * (0.4 + a.rel)).slice(0, o.limit ?? 20).map((x) => this.view(x.m, Math.round(x.rel * 100) / 100));
  }

  /** What belongs in the context of this question: standing preferences plus what matches. */
  async recall(q: string, o: { projectId?: string | null } = {}): Promise<MemoryView[]> {
    const n = this.settings.all.memory.recall; if (!n) return [];
    const prefs = this.list({ kind: 'preference', limit: 100 }).sort((a, b) => b.importance - a.importance || b.uses - a.uses).slice(0, 6);
    const found = (await this.search(q, { limit: n + prefs.length, strict: true, projectId: o.projectId ?? null })).filter((m) => !prefs.some((p) => p.id === m.id)).slice(0, n);
    const t = Date.now();
    for (const m of found) this.db.run('UPDATE memories SET last_used=?, uses=uses+1 WHERE id=?', t, m.id);
    return [...prefs, ...found];
  }

  /** Explicit requests such as "onthoud dat ..." work without any AI model. */
  parseCommand(text: string): { op: 'save'; m: NewMemory } | { op: 'forget'; q: string } | null {
    const t = text.trim().replace(/^(hey |hé |ok(e|é)? )?jarvis[,!]?\s*/i, '');
    const f = /^(?:vergeet|forget)(?:\s+(?:dat|that|alles over|everything about))?\s+(.{3,})$/i.exec(t);
    if (f) return { op: 'forget', q: f[1] };
    const s = /^(?:onthoud|remember|noteer|bewaar(?: in je geheugen)?)(?:\s*[:,]|\s+(?:dat|that|goed dat|even dat))?\s+(.{4,})$/is.exec(t);
    if (!s) return null;
    // “dat mijn kat Minoes heet” reads better, and is found better, as a main clause.
    const said = s[1].trim().replace(/^(.{3,60}?) (\S+) heet\.?$/i, '$1 heet $2');
    return { op: 'save', m: { ...this.describe(said), importance: 0.8, source: 'gesprek' } };
  }
  /** Finds the subject of a simple statement so that a later correction replaces it. */
  describe(fact: string): NewMemory {
    const m = /^(?:mijn|my|onze|our|de|het|the)\s+(.{2,50}?)\s+(?:is|zijn|heet|heten|are|staat op|draait op)\s+.+/i.exec(fact) ?? /^(ik (?:woon|werk|heet)|i (?:live|work))\b/i.exec(fact);
    const pref = /\b(liever|voorkeur|altijd|nooit|hou(d)? van|favoriete?|vind .*(fijn|leuk|irritant|mooi)|prefer|favou?rite|always|never|like|hate)\b/i.test(fact);
    return { text: fact.replace(/^./, (c) => c.toUpperCase()), kind: pref ? 'preference' : 'long', slot: m ? m[1] : undefined };
  }

  /** Lets a model find durable facts in a conversation turn. Only facts stated by the user are kept. */
  async learnFrom(user: string, assistant: string, o: { projectId?: string | null; signal?: AbortSignal } = {}): Promise<number> {
    if (!this.settings.all.memory.autoLearn || user.length < 12 || looksSecret(user)) return 0;
    if (!/\b(ik|mijn|mij|wij|onze|ons|i|my|me|we|our|altijd|nooit|voortaan|always|never|from now on)\b/i.test(user)) return 0;
    const r = await this.ai.json<{ memories: any[] }>(
      'Je haalt blijvende feiten over de gebruiker uit een bericht: voorkeuren, vaste gegevens, afspraken, projecten en apparaten. Neem alleen op wat de gebruiker zelf letterlijk stelt en wat over een maand nog nuttig is. Geen vragen, geen eenmalige opdrachten, geen algemene kennis, geen wachtwoorden, geen medische, religieuze, politieke of seksuele gegevens. Meestal is de lijst leeg.\nSchema: {"memories":[{"text":"korte zin in de taal van de gebruiker","kind":"long|preference|project","slot":"waar het over gaat, 1-3 woorden","importance":0.1-1}]}',
      `Bericht van de gebruiker:\n${user.slice(0, 3000)}\n\nAntwoord van JARVIS (alleen context):\n${assistant.slice(0, 600)}`,
      { agent: 'learning', signal: o.signal, maxTokens: 500, validate: (v) => (Array.isArray(v?.memories) ? null : '"memories" moet een lijst zijn.') });
    const said = new Set(words(user).map(stem)); let n = 0;
    for (const m of r.memories.slice(0, 5)) {
      if (typeof m?.text !== 'string' || m.text.length < 6) continue;
      // Guard against invention: most content words must come from what the user really wrote.
      const w = words(m.text).map(stem).filter((x) => !/^gebruik/.test(x) && x !== 'user');
      if (!w.length || w.filter((x) => said.has(x)).length / w.length < 0.5) continue;
      try { const x = this.add({ text: m.text, kind: ['long', 'preference', 'project'].includes(m.kind) ? (m.kind === 'project' && !o.projectId ? 'long' : m.kind) : 'long', slot: typeof m.slot === 'string' ? m.slot : undefined, importance: Number(m.importance) || 0.5, confidence: 0.7, source: 'automatisch', projectId: m.kind === 'project' ? o.projectId : null }, 'jarvis'); if (x.action !== 'samengevoegd') n++; } catch { /* secret or invalid: skip */ }
    }
    return n;
  }

  /** Fills in real embeddings in the background once an embedding model is available. */
  async embedPending(): Promise<void> {
    if (this.embedding) return;
    this.embedding = true;
    try {
      const e = await this.ai.embedder(); if (!e) return;
      for (;;) {
        const rows = this.db.all<Memory>('SELECT * FROM memories WHERE deleted=0 AND embed_model<>? LIMIT 16', e.id); if (!rows.length) return;
        const vecs = await e.embed(rows.map((r) => r.text));
        rows.forEach((r, i) => this.db.run('UPDATE memories SET vec=?, embed_model=? WHERE id=?', toBlob(unit(vecs[i])), e.id, r.id));
      }
    } catch (err) { this.log.debug('Embeddings bijwerken lukt nu niet', errMsg(err)); } finally { this.embedding = false; }
  }

  /** Daily clean-up: expired short-term items disappear, deleted items are really gone after 30 days. */
  maintain(): { expired: number; purged: number; stale: number } {
    const t = Date.now();
    const expired = this.db.all<Memory>("SELECT * FROM memories WHERE deleted=0 AND kind='short' AND valid_until<?", t);
    for (const m of expired) this.remove(m.id, 'jarvis');
    const purged = this.db.run('DELETE FROM memories WHERE deleted=1 AND updated_at<?', t - 30 * DAY).changes;
    this.db.run('DELETE FROM memory_history WHERE ts<? AND mem_id NOT IN (SELECT id FROM memories)', t - 90 * DAY);
    return { expired: expired.length, purged, stale: this.list({ state: 'verouderd', limit: 5000 }).length };
  }
  export(): any[] { return this.list({ limit: 100_000 }).map(({ kind, text, tags, importance, confidence, project_id, created_at, valid_until }) => ({ kind, text, tags: tags ? tags.split(',') : [], importance, confidence, project_id, created_at, valid_until })); }
  import(rows: any[]): number { let n = 0; for (const r of rows.slice(0, 20_000)) { try { const tags: string[] = Array.isArray(r.tags) ? r.tags.map(String) : []; const slot = tags.find((x) => x.startsWith('slot:'))?.slice(5); if (this.add({ kind: r.kind, text: String(r.text), tags: tags.filter((x) => !x.startsWith('slot:')), slot, importance: r.importance, confidence: r.confidence, source: 'import' }).action !== 'samengevoegd') n++; } catch { /* skip invalid rows */ } } return n; }
}
