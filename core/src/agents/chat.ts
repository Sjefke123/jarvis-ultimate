import type { Core } from '../core.ts';
import type { Msg } from '../ai/types.ts';
import { AiError } from '../ai/types.ts';
import { HttpError } from '../lib/http.ts';
import { errMsg, estimateTokens, id, parseJson, truncate } from '../lib/util.ts';
import { looksSecret } from '../lib/log.ts';
import { agent as def, pickAgent } from './defs.ts';
import { clean, quick, plain } from './quick.ts';

export interface ChatInput { convId?: string; text: string; images?: string[]; agent?: string; projectId?: string | null; model?: string; provider?: string; prefer?: string; voice?: boolean; origin?: string; signal: AbortSignal; emit(event: string, data: any): void }
export interface ChatOutput { convId: string; messageId: string; text: string; ok: boolean; meta: any }

export class Chat {
  private k: Core; constructor(k: Core) { this.k = k; }
  list(o: { q?: string; archived?: boolean; projectId?: string; limit?: number } = {}): any[] {
    const like = `%${(o.q ?? '').replace(/[%_\\]/g, '\\$&')}%`;
    return this.k.db.all(`SELECT c.*, (SELECT content FROM messages m WHERE m.conv_id=c.id ORDER BY created_at DESC, rowid DESC LIMIT 1) AS preview FROM conversations c WHERE archived=? AND (?='' OR project_id=?) AND (?='' OR title LIKE ? ESCAPE '\\' OR EXISTS(SELECT 1 FROM messages m WHERE m.conv_id=c.id AND m.content LIKE ? ESCAPE '\\')) ORDER BY updated_at DESC LIMIT ?`, o.archived ? 1 : 0, o.projectId ?? '', o.projectId ?? '', o.q ?? '', like, like, Math.min(500, o.limit ?? 100)).map((c) => ({ ...c, summary: undefined, preview: truncate(c.preview ?? '', 120, false) }));
  }
  row(cid: string): any { const c = this.k.db.get('SELECT * FROM conversations WHERE id=?', cid); if (!c) throw new HttpError(404, 'Gesprek niet gevonden.'); return c; }
  messages(cid: string, limit = 400): any[] { this.row(cid); return this.k.db.all('SELECT * FROM (SELECT m.rowid rid, m.*, f.rating FROM messages m LEFT JOIN feedback f ON f.message_id=m.id WHERE conv_id=? ORDER BY created_at DESC, m.rowid DESC LIMIT ?) ORDER BY created_at, rid', cid, limit).map((m) => ({ ...m, meta: parseJson(m.meta, {}) })); }
  update(cid: string, p: { title?: string; archived?: boolean; projectId?: string | null }): any { this.row(cid); if (p.title !== undefined) this.k.db.run('UPDATE conversations SET title=? WHERE id=?', p.title.slice(0, 120) || 'Gesprek', cid); if (p.archived !== undefined) this.k.db.run('UPDATE conversations SET archived=? WHERE id=?', p.archived ? 1 : 0, cid); if (p.projectId !== undefined) this.k.db.run('UPDATE conversations SET project_id=? WHERE id=?', p.projectId, cid); this.k.bus.emit('chat.changed', { id: cid }); return this.row(cid); }
  remove(cid: string): void { this.row(cid); this.k.db.tx(() => { this.k.db.run('DELETE FROM messages WHERE conv_id=?', cid); this.k.db.run('DELETE FROM conversations WHERE id=?', cid); }); this.k.bus.emit('chat.changed', { id: cid, removed: true }); }
  add(cid: string, role: string, content: string, meta: any = {}, mid = id('msg'), at = Date.now()): string { this.k.db.run('INSERT OR IGNORE INTO messages(id,conv_id,role,content,meta,created_at) VALUES(?,?,?,?,?,?)', mid, cid, role, content, JSON.stringify(meta), at); this.k.db.run('UPDATE conversations SET updated_at=max(updated_at,?) WHERE id=?', at, cid); return mid; }
  ensure(cid: string | undefined, text: string, o: { projectId?: string | null; origin?: string; at?: number } = {}): string {
    if (cid && this.k.db.get('SELECT 1 FROM conversations WHERE id=?', cid)) return cid; if (cid && !/^cnv_[\w-]{6,40}$/.test(cid)) throw new HttpError(400, 'Ongeldig gespreksnummer.');
    const nid = cid ?? id('cnv'), t = o.at ?? Date.now(); this.k.db.run('INSERT INTO conversations(id,title,created_at,updated_at,project_id,origin) VALUES(?,?,?,?,?,?)', nid, title(text), t, t, o.projectId ?? null, o.origin ?? 'web'); this.k.bus.emit('chat.changed', { id: nid }); return nid;
  }

  private history(cid: string, budget = 9000): Msg[] {
    const c = this.row(cid), rows = this.k.db.all('SELECT role,content FROM messages WHERE conv_id=? AND created_at>? AND role IN (\'user\',\'assistant\') ORDER BY created_at DESC, rowid DESC LIMIT 60', cid, c.summary_upto ?? 0), out: Msg[] = []; let n = 0;
    for (const r of rows) { const t = estimateTokens(r.content); if (n + t > budget && out.length) break; n += t; out.unshift({ role: r.role, content: truncate(r.content, 12_000) }); }
    if (c.summary) out.unshift({ role: 'user', content: `[Samenvatting van het eerdere gesprek]\n${c.summary}` }, { role: 'assistant', content: 'Begrepen.' }); return out;
  }
  /** Long conversations are summarised in the background so they stay fast and cheap. */
  private async condense(cid: string): Promise<void> {
    const c = this.row(cid), rows = this.k.db.all('SELECT role,content,created_at FROM messages WHERE conv_id=? AND created_at>? ORDER BY created_at, rowid', cid, c.summary_upto ?? 0), total = rows.reduce((n, r) => n + estimateTokens(r.content), 0); if (rows.length < 24 && total < 8000) return;
    const old = rows.slice(0, -8); if (old.length < 6) return;
    const r = await this.k.ai.chat({ messages: [{ role: 'system', content: 'Vat het gesprek samen in maximaal 200 woorden: doelen, besluiten, belangrijke gegevens en open punten. Alleen feiten uit het gesprek.' }, { role: 'user', content: `${c.summary ? `Eerdere samenvatting:\n${c.summary}\n\n` : ''}${old.map((m) => `${m.role === 'user' ? 'Gebruiker' : 'JARVIS'}: ${truncate(m.content, 1500)}`).join('\n')}` }], maxTokens: 500, noThink: true }, { kind: 'simple', agent: 'learning' });
    if (r.text.trim()) this.k.db.run('UPDATE conversations SET summary=?, summary_upto=? WHERE id=?', r.text.trim(), old.at(-1)!.created_at, cid);
  }

  async send(i: ChatInput): Promise<ChatOutput> {
    const k = this.k, text = i.text.trim(); if (!text && !i.images?.length) throw new HttpError(400, 'Typ eerst een bericht.'); if (text.length > 200_000) throw new HttpError(413, 'Dit bericht is te lang.');
    const images = (i.images ?? []).slice(0, 4); for (const u of images) if (!/^data:image\/(png|jpe?g|webp|gif);base64,[\w+/=]+$/.test(u) || u.length > 12_000_000) throw new HttpError(400, 'Deze afbeelding kan niet worden gebruikt (png, jpg, webp of gif tot 8 MB).');
    const cid = this.ensure(i.convId, text || 'Afbeelding', { projectId: i.projectId, origin: i.origin }), t0 = Date.now(), hist = this.history(cid), secret = looksSecret(text), runId = id('run');
    this.add(cid, 'user', text, { ...(images.length ? { images } : {}), ...(i.voice ? { voice: true } : {}) }); const mid = id('msg'); const steps: any[] = [];
    const emit = (e: string, d: any): void => { if (e === 'tool.end') steps.push({ name: d.name, title: d.title, ok: d.ok, ms: d.ms, output: d.output, agent: d.agent }); i.emit(e, { ...d, runId }); }; emit('run.start', { convId: cid, messageId: mid });
    const off = k.bus.on('approval.*', (e) => { if (e.name === 'approval.done' || e.data.run_id === runId) i.emit(e.name === 'approval.done' ? 'approval.done' : 'approval', e.data); });
    let out: { text: string; ok: boolean; meta: any };
    try {
      const chosen = i.agent && i.agent !== 'auto' ? i.agent : null, q = !images.length && !chosen && !i.model ? await quick(k, text, { actor: { type: 'agent', id: 'main' }, runId, signal: i.signal, agent: 'main', convId: cid, projectId: i.projectId, depth: 0, emit }) : null;
      if (q) { out = { text: q.text, ok: q.ok, meta: { quick: q.via, agent: 'main' } }; k.perms.endRun(runId); }
      else if (!images.length && !chosen && !i.model && plain(text)) {
        const en = k.settings.all.general.language === 'en';
        const r: any = await k.ai.chat({ messages: [{ role: 'system', content: en ? 'You are JARVIS. Answer in one or two short sentences.' : 'Je bent JARVIS. Antwoord in één of twee korte zinnen.' }, ...hist.slice(-4), { role: 'user', content: text }], signal: i.signal, maxTokens: i.voice ? 200 : 500, noThink: true, onDelta: (t: string) => emit('delta', { text: t }) } as any, { kind: 'simple', prefer: i.prefer } as any);
        out = { text: r.text, ok: true, meta: { agent: 'main', provider: r.provider, providerName: r.providerName, model: r.model, local: r.local, via: r.via, kind: 'simple' } }; k.perms.endRun(runId);
      }
      else {
        const aid = chosen && def(chosen) ? chosen : pickAgent(text); if (aid !== 'main') emit('agent', { agent: aid, state: 'start' });
        const r = await k.runner.run({ agent: aid, goal: text || 'Wat staat er op deze afbeelding?', history: hist, images, convId: cid, projectId: i.projectId ?? this.row(cid).project_id, signal: i.signal, runId, voice: i.voice, model: i.model, provider: i.provider, prefer: i.prefer, emit });
        out = { text: r.text, ok: r.ok, meta: { agent: r.agent, provider: r.model?.provider, providerName: r.model?.providerName, model: r.model?.model, local: r.model?.local, via: r.model?.via, kind: r.kind, tokens: r.tokens, workflow: r.workflow, stopped: r.stopped, evaluation: r.evaluation && { verdict: r.evaluation.verdict, score: r.evaluation.score, issues: r.evaluation.issues } } };
      }
    } catch (e) {
      const stop = i.signal.aborted || (e instanceof AiError && e.kind === 'aborted'); out = { text: stop ? 'Gestopt.' : errMsg(e), ok: false, meta: { error: !stop, stopped: stop ? 'gebruiker' : undefined, code: e instanceof AiError ? e.kind : undefined } }; if (!stop) k.learning.errorSeen('chat', errMsg(e));
    } finally { off(); }
    out.meta = { ...out.meta, ms: Date.now() - t0, ...(steps.length ? { steps } : {}) }; this.add(cid, 'assistant', out.text, out.meta, mid); const res: ChatOutput = { convId: cid, messageId: mid, text: out.text, ok: out.ok, meta: out.meta }; i.emit(out.meta.error ? 'error' : 'final', { ...res, runId, message: out.text }); k.bus.emit('chat.message', { id: cid, messageId: mid });
    if (out.ok && !secret) { if (out.meta.quick) k.learning.commandSeen(clean(text)); else k.learning.afterTurn(text, out.text, i.projectId ?? null); if (!out.meta.quick) void this.condense(cid).catch(() => undefined); } return res;
  }
}
function title(t: string): string { const x = clean(t.replace(/```[\s\S]*?```/g, ' code ').replace(/\s+/g, ' ')); return truncate(x.replace(/^./, (c) => c.toUpperCase()), 60, false) || 'Nieuw gesprek'; }
