import type { Db } from '../lib/db.ts';
import type { Bus } from '../lib/bus.ts';
import type { Log } from '../lib/log.ts';
import { looksSecret } from '../lib/log.ts';
import type { Vault } from '../security/vault.ts';
import type { BotPref, SettingsStore } from '../config.ts';
import { HttpError } from '../lib/http.ts';
import { clamp, errMsg, estimateTokens, extractJson, id, isObj, parseJson, sha256 } from '../lib/util.ts';
import { battery, type Battery } from './hardware.ts';
import { LocalEngine } from './local.ts';
import { OllamaProvider, OpenAiProvider, PRESETS } from './providers.ts';
import { AiError, textOf, type ChatRequest, type ChatResult, type ModelInfo, type Msg, type Provider, type TaskKind, type ToolSpec } from './types.ts';

export interface ProviderRow { id: string; type: string; name: string; base_url: string; secret: string | null; enabled: number; priority: number; options: string }
export interface RouteHint { kind?: TaskKind; agent?: string; provider?: string; model?: string; prefer?: BotPref; minQuality?: number; sensitive?: boolean; cacheable?: boolean; onReset?: (reason: string) => void; onRoute?: (r: { provider: string; providerName: string; model: string; local: boolean }) => void }
export interface RoutedResult extends ChatResult { provider: string; providerName: string; model: string; local: boolean; kind: TaskKind; tried: { model: string; error: string }[]; cached: boolean }
export interface Candidate { m: ModelInfo; score: number; why: string[] }

/** Minimum quality a kind of work asks for; below it a model is only used when nothing better answers. */
const NEED: Record<TaskKind, { q: number; speed: number; quality: number }> = {
  simple: { q: 32, speed: 0.75, quality: 0.6 }, chat: { q: 48, speed: 0.4, quality: 1 }, extract: { q: 42, speed: 0.5, quality: 0.9 }, agent: { q: 60, speed: 0.25, quality: 1.3 },
  code: { q: 68, speed: 0.12, quality: 1.6 }, reasoning: { q: 72, speed: 0.08, quality: 1.7 }, vision: { q: 45, speed: 0.25, quality: 1.1 }, long: { q: 55, speed: 0.2, quality: 1.1 },
};
const CODE_RE = /```|\b(code|coderen|programmeer|script|functie|function|bug|debug|compile|refactor|typescript|javascript|python|java|kotlin|rust|sql|regex|api[- ]?endpoint|plugin|dockerfile|stack ?trace|unit ?test)\b/i;
const REASON_RE = /\b(waarom|bereken|analyseer|vergelijk|bewijs|strategie|plan|stap voor stap|afweging|architectuur|why|calculate|analy[sz]e|compare|prove|step by step|trade-?off|optimaliseer|optimi[sz]e|diagnos)/i;

/** What kind of work is this? Cheap rules, no model needed. */
export function classifyTask(messages: Msg[], tools: boolean): { kind: TaskKind; tokens: number } {
  const last = [...messages].reverse().find((m) => m.role === 'user'), t = last ? textOf(last.content) : '';
  const tokens = messages.reduce((n, m) => n + estimateTokens(textOf(m.content)), 0);
  if (messages.some((m) => Array.isArray(m.content) && m.content.some((p) => p.type === 'image_url'))) return { kind: 'vision', tokens };
  if (CODE_RE.test(t)) return { kind: 'code', tokens };
  if (tokens > 24_000) return { kind: 'long', tokens };
  if (tools) return { kind: 'agent', tokens };
  if (REASON_RE.test(t) && t.length > 60) return { kind: 'reasoning', tokens };
  return { kind: t.length < 90 ? 'simple' : 'chat', tokens };
}

export class AiRouter {
  private db: Db; private vault: Vault; private settings: SettingsStore; private log: Log; private bus: Bus;
  readonly local: LocalEngine;
  private providers = new Map<string, Provider>();
  private rows = new Map<string, ProviderRow>();
  private modelCache = new Map<string, { at: number; models: ModelInfo[]; error?: string }>();
  private loading = new Map<string, Promise<ModelInfo[]>>();
  private cooldown = new Map<string, { until: number; reason: string; kind: string; strikes: number }>();
  private noTools = new Set<string>();
  private bat: { at: number; b: Battery } = { at: 0, b: { present: false, level: 100, charging: true } };

  constructor(db: Db, vault: Vault, settings: SettingsStore, local: LocalEngine, log: Log, bus: Bus) {
    this.db = db; this.vault = vault; this.settings = settings; this.local = local; this.log = log; this.bus = bus;
    this.reload();
    bus.on('models.changed', () => this.modelCache.delete('local'));
  }

  // ---- providers ----------------------------------------------------------------------------------------------
  reload(): void {
    this.providers.clear(); this.rows.clear();
    this.providers.set('local', this.local);
    for (const r of this.db.all<ProviderRow>('SELECT * FROM providers')) {
      this.rows.set(r.id, r);
      if (!r.enabled) continue;
      const options = parseJson(r.options, {}), key = r.secret ? this.vault.get(r.secret) ?? '' : '';
      this.providers.set(r.id, r.type === 'ollama' ? new OllamaProvider({ id: r.id, name: r.name, baseUrl: r.base_url, key, options }) : new OpenAiProvider({ id: r.id, type: r.type, name: r.name, baseUrl: r.base_url, key, options }));
    }
    for (const k of [...this.modelCache.keys()]) if (!this.providers.has(k)) this.modelCache.delete(k);
  }
  provider(pid: string): Provider | undefined { return this.providers.get(pid); }

  save(input: { id?: string; type?: string; name?: string; baseUrl?: string; key?: string | null; enabled?: boolean; priority?: number; options?: Record<string, unknown> }): string {
    const cur = input.id ? this.rows.get(input.id) : undefined;
    if (input.id && !cur) throw new HttpError(404, 'Aanbieder niet gevonden.');
    const type = input.type ?? cur?.type ?? 'openai', baseUrl = (input.baseUrl ?? cur?.base_url ?? '').trim().replace(/\/+$/, '');
    if (!['openai', 'freellmapi', 'ollama'].includes(type)) throw new HttpError(400, 'Onbekend soort aanbieder.');
    let u: URL; try { u = new URL(baseUrl); } catch { throw new HttpError(400, 'Vul een volledig adres in, bijvoorbeeld http://192.168.1.10:3001/v1'); }
    if (!/^https?:$/.test(u.protocol)) throw new HttpError(400, 'Het adres moet met http:// of https:// beginnen.');
    const pid = cur?.id ?? id('prov', 10), secret = `provider:${pid}`;
    if (input.key) this.vault.set(secret, input.key.trim(), `Sleutel voor ${input.name ?? cur?.name ?? type}`);
    if (input.key === null) this.vault.delete(secret);
    const name = (input.name ?? cur?.name ?? PRESETS.find((p) => p.type === type)?.name ?? 'AI').slice(0, 60);
    this.db.run('INSERT INTO providers(id,type,name,base_url,secret,enabled,priority,options,created_at) VALUES(?,?,?,?,?,?,?,?,?) ON CONFLICT(id) DO UPDATE SET type=excluded.type,name=excluded.name,base_url=excluded.base_url,secret=excluded.secret,enabled=excluded.enabled,priority=excluded.priority,options=excluded.options',
      pid, type, name, baseUrl, this.vault.has(secret) ? secret : null, (input.enabled ?? !!(cur?.enabled ?? 1)) ? 1 : 0, clamp(input.priority ?? cur?.priority ?? (type === 'freellmapi' ? 80 : 50), 0, 100), JSON.stringify({ ...parseJson(cur?.options, {}), ...input.options }), Date.now());
    this.clearCooldown(pid); this.modelCache.delete(pid); this.reload(); this.bus.emit('models.changed', { provider: pid });
    return pid;
  }
  remove(pid: string): void {
    if (!this.rows.has(pid)) throw new HttpError(404, 'Aanbieder niet gevonden.');
    this.db.run('DELETE FROM providers WHERE id=?', pid); this.vault.delete(`provider:${pid}`); this.modelCache.delete(pid); this.reload(); this.bus.emit('models.changed', { provider: pid });
  }
  clearCooldown(prefix: string): void { for (const k of [...this.cooldown.keys()]) if (k === prefix || k.startsWith(prefix + '|')) this.cooldown.delete(k); }

  /** Looks for AI that is already running on this computer. */
  async discover(): Promise<{ type: string; name: string; baseUrl: string; known: boolean; needsKey: boolean }[]> {
    const probes = [{ type: 'freellmapi', name: 'FreeLLMAPI', baseUrl: 'http://127.0.0.1:3001/v1', probe: 'http://127.0.0.1:3001/v1/models' }, { type: 'ollama', name: 'Ollama', baseUrl: 'http://127.0.0.1:11434', probe: 'http://127.0.0.1:11434/api/tags' }, { type: 'openai', name: 'LM Studio', baseUrl: 'http://127.0.0.1:1234/v1', probe: 'http://127.0.0.1:1234/v1/models' }, { type: 'openai', name: 'llama.cpp-server', baseUrl: 'http://127.0.0.1:8080/v1', probe: 'http://127.0.0.1:8080/v1/models' }];
    const hits = await Promise.all(probes.map(async (p) => {
      try {
        const r = await fetch(p.probe, { signal: AbortSignal.timeout(1500) }), body = await r.text();
        const looksRight = p.type === 'ollama' ? r.ok && body.includes('"models"') : r.status === 401 || (r.ok && /"(data|object)"/.test(body));
        return looksRight ? { type: p.type, name: p.name, baseUrl: p.baseUrl, needsKey: r.status === 401, known: [...this.rows.values()].some((x) => x.base_url.replace('localhost', '127.0.0.1') === p.baseUrl) } : null;
      } catch { return null; }
    }));
    return hits.filter((x) => x !== null);
  }

  async modelsOf(pid: string, fresh = false): Promise<ModelInfo[]> {
    const p = this.providers.get(pid); if (!p) return [];
    const c = this.modelCache.get(pid), ttl = pid === 'local' ? 5_000 : c?.error ? 30_000 : 600_000;
    if (c && !fresh && Date.now() - c.at < ttl) return c.models;
    let l = this.loading.get(pid);
    if (!l) {
      l = p.models().then((models) => { this.modelCache.set(pid, { at: Date.now(), models }); return models; }, (e) => { this.modelCache.set(pid, { at: Date.now(), models: c?.models ?? [], error: errMsg(e) }); return c?.models ?? []; }).finally(() => this.loading.delete(pid));
      this.loading.set(pid, l);
    }
    return l;
  }
  async allModels(fresh = false): Promise<ModelInfo[]> { return (await Promise.all([...this.providers.keys()].map((k) => this.modelsOf(k, fresh)))).flat(); }

  async status(): Promise<any> {
    const provs = await Promise.all([...this.rows.values()].map(async (r) => {
      const models = r.enabled ? await this.modelsOf(r.id) : [], cd = this.cooldown.get(r.id), err = this.modelCache.get(r.id)?.error;
      return { id: r.id, type: r.type, name: r.name, baseUrl: r.base_url, enabled: !!r.enabled, priority: r.priority, hasKey: !!r.secret, options: parseJson(r.options, {}), local: this.providers.get(r.id)?.local ?? false, models: models.length, usable: models.filter((m) => m.caps.chat && m.ready !== false).length, error: err ?? null, cooldown: cd && cd.until > Date.now() ? { until: cd.until, reason: cd.reason } : null, ok: !!r.enabled && !err && models.length > 0 };
    }));
    const localModels = await this.modelsOf('local');
    return { mode: this.settings.all.ai.mode, providers: provs, localModels: localModels.length, running: this.local.status(), ready: provs.some((p) => p.ok) || localModels.some((m) => m.caps.chat) };
  }

  // ---- choosing -----------------------------------------------------------------------------------------------
  private async batteryState(): Promise<Battery> { if (Date.now() - this.bat.at > 60_000) this.bat = { at: Date.now(), b: await battery() }; return this.bat.b; }
  private key = (m: ModelInfo) => `${m.provider}|${m.id}`;
  private cooling(m: ModelInfo): boolean { const t = Date.now(); return (this.cooldown.get(m.provider)?.until ?? 0) > t || (this.cooldown.get(this.key(m))?.until ?? 0) > t; }

  async rank(kind: TaskKind, need: { tools: boolean; vision: boolean; tokens: number }, hint: RouteHint = {}): Promise<Candidate[]> {
    const s = this.settings.all, bot = hint.agent ? s.ai.bots[hint.agent] : undefined, prefer: BotPref = hint.prefer ?? bot?.prefer ?? 'auto';
    const w = { ...NEED[kind] }; if (hint.minQuality) w.q = Math.max(w.q, hint.minQuality);
    if (prefer === 'snel') { w.speed *= 2.5; w.q -= 14; } if (prefer === 'slim') { w.quality *= 1.6; w.speed *= 0.3; w.q += 12; }
    const [models, bat] = [await this.allModels(), await this.batteryState()], running = new Set(this.local.status().map((r) => r.id));
    const saver = bat.present && !bat.charging && bat.level < s.ai.batteryMin;
    const stats = new Map(this.db.all('SELECT * FROM model_stats').map((r) => [`${r.provider}|${r.model}|${r.kind}`, r]));
    const bench = new Map(this.db.all('SELECT * FROM benchmarks').map((r) => [`${r.provider}|${r.model}`, r]));
    const fixed = hint.model ? { provider: hint.provider ?? '', model: hint.model } : bot?.model ? bot : null;
    const out: Candidate[] = [];
    for (const m of models) {
      const isLocal = m.local, why: string[] = [];
      if (!m.caps.chat || m.ready === false || (need.vision && !m.caps.vision)) continue;
      if (s.ai.mode === 'local-only' && !isLocal) continue;
      const isFixed = fixed ? m.id === fixed.model && (!fixed.provider || m.provider === fixed.provider) : !!hint.provider && m.provider === hint.provider;
      if (m.free === false && !s.ai.allowPaid && !isFixed) continue;
      if (m.ctx && need.tokens + 600 > m.ctx) continue;
      const st = stats.get(`${this.key(m)}|${kind}`), learned = st ? clamp(st.score * 4, -14, 14) : 0, q = m.quality + learned;
      let score = w.quality * (q >= w.q ? 1 + (q - w.q) / 260 : 1 - ((w.q - q) / w.q) * 1.7);
      if (learned) why.push(`feedback ${learned > 0 ? '+' : ''}${Math.round(learned)}`);
      const tps = st?.tps ?? bench.get(this.key(m))?.tps ?? (isLocal ? clamp(60 / Math.max(0.6, m.params ?? 4), 3, 90) : m.virtual && /fast/.test(m.id) ? 140 : m.quality < 75 ? 90 : 55);
      const ttft = st?.ttft ?? (isLocal ? 500 : 900);
      score += w.speed * clamp(Math.log2(tps / 8) / 4, -0.5, 1) - w.speed * clamp(ttft / 8000, 0, 0.6);
      if (st && st.calls >= 3) { const bad = st.fails / st.calls; score -= bad * 0.9; if (bad > 0.3) why.push('vaak storing'); }
      if (need.tools && (!m.caps.tools || this.noTools.has(this.key(m)))) { score -= 0.45; why.push('geen ingebouwde tools'); }
      if (isLocal) {
        if (running.has(m.id)) score += 0.12; else if (kind === 'simple' && m.provider === 'local') score -= 0.12;
        if (s.ai.mode === 'local' || prefer === 'lokaal') score += 1.2;
        if (s.ai.mode === 'online' || prefer === 'online') score -= 0.9;
        if (hint.sensitive && s.ai.sensitiveLocal) { score += 1.4; why.push('gevoelig: lokaal'); }
        if (saver) { score -= 0.8; why.push('accu bijna leeg'); }
      } else {
        score += ((this.rows.get(m.provider)?.priority ?? 50) - 50) / 120;
        if (m.free === false) score -= 0.25;
      }
      if (m.virtual) score += /smart/.test(m.id) ? (w.q >= 60 ? 0.12 : -0.1) : /fast/.test(m.id) ? (w.q < 50 ? 0.12 : -0.15) : /^auto$/.test(m.id) ? 0.02 : -0.2;
      if (isFixed) { score += 50; why.push('zelf gekozen'); }
      out.push({ m, score, why });
    }
    return out.sort((a, b) => b.score - a.score);
  }

  /** Best chain for this request: strongest first, spread over providers so one outage cannot block an answer. */
  private async chain(kind: TaskKind, need: { tools: boolean; vision: boolean; tokens: number }, hint: RouteHint): Promise<ModelInfo[]> {
    const ranked = await this.rank(kind, need, hint), per = new Map<string, number>(), out: ModelInfo[] = [], cooled: ModelInfo[] = [];
    for (const { m } of ranked) {
      const n = per.get(m.provider) ?? 0;
      if (n >= 3) continue;
      if (this.cooling(m)) { cooled.push(m); continue; }
      per.set(m.provider, n + 1); out.push(m);
      if (out.length >= 7) break;
    }
    // Everything cooling down is still better than no attempt at all.
    return out.length ? out : cooled.slice(0, 3);
  }

  private punish(m: ModelInfo, e: AiError): void {
    const model = ['rate', 'context', 'no_model', 'empty', 'bad_request', 'tools'].includes(e.kind) || (e.kind === 'credit' && this.rows.get(m.provider)?.type === 'freellmapi');
    const k = model ? this.key(m) : m.provider, strikes = (this.cooldown.get(k)?.strikes ?? 0) + 1;
    const base = { auth: 1800, credit: 3600, rate: e.retryAfter || 60, no_model: 3600, network: 20, timeout: 45, server: e.retryAfter || 20, empty: 60, bad_request: 60, context: 0, tools: 0, aborted: 0 }[e.kind];
    if (base) this.cooldown.set(k, { until: Date.now() + Math.min(base * Math.min(strikes, 6), 7200) * 1000, reason: e.message, kind: e.kind, strikes });
    if ((e.kind === 'auth' || e.kind === 'credit') && strikes === 1) this.bus.emit('ai.problem', { provider: m.provider, kind: e.kind, message: e.message });
  }

  private record(m: ModelInfo, kind: TaskKind, hint: RouteHint, r: ChatResult | null, e: AiError | null): void {
    const tps = r && r.completionTokens > 8 && r.ms > r.ttftMs ? r.completionTokens / ((r.ms - r.ttftMs) / 1000) : null;
    this.db.run('INSERT INTO ai_calls(ts,provider,model,via,kind,agent,local,ok,error,prompt_tokens,completion_tokens,ttft,ms) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)', Date.now(), m.provider, m.id, r?.via ?? null, kind, hint.agent ?? null, m.local ? 1 : 0, e ? 0 : 1, e ? `${e.kind}: ${e.message}`.slice(0, 500) : null, r?.promptTokens ?? 0, r?.completionTokens ?? 0, r?.ttftMs ?? null, r?.ms ?? null);
    this.db.run(`INSERT INTO model_stats(provider,model,kind,calls,fails,ttft,tps,updated_at) VALUES(?,?,?,1,?,?,?,?) ON CONFLICT(provider,model,kind) DO UPDATE SET calls=calls+1, fails=fails+excluded.fails,
      ttft=CASE WHEN excluded.ttft IS NULL THEN ttft WHEN ttft IS NULL THEN excluded.ttft ELSE ttft*0.7+excluded.ttft*0.3 END, tps=CASE WHEN excluded.tps IS NULL THEN tps WHEN tps IS NULL THEN excluded.tps ELSE tps*0.7+excluded.tps*0.3 END, updated_at=excluded.updated_at`,
      m.provider, m.id, kind, e ? 1 : 0, r?.ttftMs ?? null, tps, Date.now());
  }
  /** Feedback from the user moves a model up or down for this kind of work. */
  vote(provider: string, model: string, kind: string, rating: number): void {
    this.db.run('INSERT INTO model_stats(provider,model,kind,score,votes,updated_at) VALUES(?,?,?,?,1,?) ON CONFLICT(provider,model,kind) DO UPDATE SET score=max(-4,min(4,score*0.92+excluded.score)), votes=votes+1, updated_at=excluded.updated_at', provider, model, kind, rating, Date.now());
  }

  // ---- calling ------------------------------------------------------------------------------------------------
  async chat(req: ChatRequest, hint: RouteHint = {}): Promise<RoutedResult> {
    const c = classifyTask(req.messages, !!req.tools?.length), kind = hint.kind ?? c.kind;
    const need = { tools: !!req.tools?.length, vision: c.kind === 'vision', tokens: c.tokens + (req.maxTokens ?? 800) + estimateTokens(JSON.stringify(req.tools ?? [])) };
    const sensitive = hint.sensitive ?? req.messages.some((m) => m.role === 'user' && looksSecret(textOf(m.content)));
    const cacheKey = hint.cacheable && this.settings.all.ai.cache && !need.tools ? sha256(JSON.stringify([kind, hint.model, req.json, req.messages])) : null;
    if (cacheKey) {
      const hit = this.db.get<{ value: string }>('SELECT value FROM ai_cache WHERE key=? AND created_at>?', cacheKey, Date.now() - 86400_000);
      if (hit) { this.db.run('UPDATE ai_cache SET hits=hits+1 WHERE key=?', cacheKey); const r = JSON.parse(hit.value) as RoutedResult; req.onDelta?.(r.text); return { ...r, cached: true, ms: 0, ttftMs: 0 }; }
    }
    const chain = await this.chain(kind, need, { ...hint, sensitive }), tried: { model: string; error: string }[] = [];
    if (!chain.length) throw new AiError('no_model', await this.explainNoModel(need.vision));
    for (const m of chain) {
      const p = this.providers.get(m.provider); if (!p) continue;
      const nativeTools = m.caps.tools && !this.noTools.has(this.key(m));
      let emitted = false;
      const attempt = async (native: boolean): Promise<RoutedResult> => {
        hint.onRoute?.({ provider: m.provider, providerName: p.name, model: m.id, local: m.local });
        const textMode = need.tools && !native;
        const r = await p.chat(m.id, { temperature: this.settings.all.ai.temperature, ...req, ...(m.local && (m.params ?? 4) < 3 ? { noThink: true } : {}), ...(textMode ? { tools: undefined, messages: textTools(req.messages, req.tools!) } : {}), onDelta: req.onDelta && !textMode ? (t) => { emitted = true; req.onDelta!(t); } : undefined });
        if (need.tools && !r.toolCalls.length) { const rescued = rescueToolCall(r.text, req.tools!); if (rescued) { r.toolCalls = [rescued.call]; r.text = rescued.rest; if (emitted) { hint.onReset?.('tool'); emitted = false; } } }
        if (textMode && r.text) req.onDelta?.(r.text);
        this.record(m, kind, hint, r, null); this.cooldown.delete(this.key(m)); this.cooldown.delete(m.provider);
        const full: RoutedResult = { ...r, provider: m.provider, providerName: p.name, model: m.id, local: m.local, kind, tried, cached: false };
        if (cacheKey) this.db.run('INSERT OR REPLACE INTO ai_cache(key,value,created_at,hits) VALUES(?,?,?,0)', cacheKey, JSON.stringify(full), Date.now());
        return full;
      };
      try { return await attempt(nativeTools); } catch (raw) {
        let e = raw instanceof AiError ? raw : new AiError('server', errMsg(raw));
        if (e.kind === 'aborted') throw e;
        if (need.tools && nativeTools && (e.kind === 'tools' || e.kind === 'bad_request')) {
          // The server refuses the tools field: describe the tools in text instead.
          this.noTools.add(this.key(m));
          try { return await attempt(false); } catch (again) { e = again instanceof AiError ? again : new AiError('server', errMsg(again)); if (e.kind === 'aborted') throw e; }
        }
        this.punish(m, e); this.record(m, kind, hint, null, e); tried.push({ model: `${p.name} · ${m.id}`, error: e.message });
        this.log.warn(`${p.name}/${m.id} faalde (${e.kind}), volgende model proberen`, { error: e.message });
        if (emitted) hint.onReset?.(e.kind);
      }
    }
    throw new AiError('server', `Geen enkel AI-model gaf antwoord. Geprobeerd: ${tried.map((t) => `${t.model} (${t.error})`).join('; ').slice(0, 900)}`);
  }

  private async explainNoModel(vision: boolean): Promise<string> {
    if (this.settings.all.ai.mode === 'local-only') return 'Je hebt "alleen lokaal" gekozen, maar er is geen lokaal model geïnstalleerd. Installeer er een bij Modellen.';
    const all = await this.allModels();
    if (vision && all.length) return 'Geen van je modellen kan afbeeldingen bekijken. Voeg een model met beeldherkenning toe bij Modellen.';
    if (all.some((m) => m.free === false)) return 'Er zijn alleen betaalde modellen beschikbaar en die staan uit. Zet betaalde modellen aan bij Modellen of voeg een gratis aanbieder toe.';
    const err = [...this.modelCache.values()].map((c) => c.error).filter(Boolean);
    return err.length ? `Er is geen AI bereikbaar: ${err.join('; ')}` : 'Er is nog geen AI gekoppeld. Voeg FreeLLMAPI of een andere aanbieder toe bij Modellen, of installeer een lokaal model.';
  }

  /** Text in, validated JSON out. Repairs and retries once with the error as feedback. */
  async json<T = any>(system: string, user: string, hint: RouteHint & { validate?: (v: any) => string | null; maxTokens?: number; signal?: AbortSignal } = {}): Promise<T> {
    const messages: Msg[] = [{ role: 'system', content: `${system}\nAntwoord uitsluitend met geldige JSON, zonder uitleg.` }, { role: 'user', content: user }];
    let last = '';
    for (let i = 0; i < 3; i++) {
      const r = await this.chat({ messages, temperature: 0.1, maxTokens: hint.maxTokens ?? 1500, noThink: true, json: i === 0, signal: hint.signal }, { kind: 'extract', ...hint, cacheable: i === 0 && hint.cacheable });
      const v = extractJson<T>(r.text || r.reasoning);
      last = v === null ? 'Dit was geen geldige JSON.' : hint.validate?.(v) ?? '';
      if (v !== null && !last) return v;
      messages.push({ role: 'assistant', content: r.text.slice(0, 4000) || '(leeg)' }, { role: 'user', content: `${last} Geef opnieuw alleen de volledige, verbeterde JSON.` });
    }
    throw new AiError('bad_request', `Het model gaf geen bruikbare JSON: ${last}`);
  }

  // ---- embeddings, speech and speed test ------------------------------------------------------------------------
  /** Memory only leaves this computer when the user chose online embeddings. */
  async embedder(): Promise<{ id: string; embed: (t: string[]) => Promise<number[][]> } | null> {
    const mode = this.settings.all.memory.embed;
    if (mode === 'off') return null;
    const models = (await this.allModels()).filter((m) => m.caps.embed && m.ready !== false && (m.local || mode === 'online'));
    const m = models.sort((a, b) => Number(b.local) - Number(a.local) || a.quality - b.quality)[0];
    const p = m && this.providers.get(m.provider);
    return p?.embed ? { id: `${m.provider}/${m.id}`, embed: (t) => p.embed!(m.id, t) } : null;
  }

  speechProviders(): Provider[] { return [...this.providers.values()].filter((p) => p instanceof OpenAiProvider && !p.local && (p.type === 'freellmapi' || /groq|openai|mistral/i.test(p.name))).sort((a, b) => (this.rows.get(b.id)?.priority ?? 0) - (this.rows.get(a.id)?.priority ?? 0)); }
  async transcribe(wav: Uint8Array, language?: string): Promise<{ text: string; provider: string }> {
    const errs: string[] = [];
    for (const p of this.speechProviders()) { try { return { text: await p.transcribe!(wav, { language }), provider: p.name }; } catch (e) { errs.push(`${p.name}: ${errMsg(e)}`); } }
    throw new AiError('no_model', errs.length ? `Online spraakherkenning lukt niet: ${errs.join('; ')}` : 'Er is geen aanbieder met spraakherkenning gekoppeld.');
  }
  async speak(text: string, voice: string, speed: number): Promise<{ audio: Buffer; type: string; provider: string }> {
    const errs: string[] = [];
    for (const p of this.speechProviders()) { try { return { ...(await p.speak!(text, { voice: voice || undefined, speed })), provider: p.name }; } catch (e) { errs.push(`${p.name}: ${errMsg(e)}`); } }
    throw new AiError('no_model', errs.length ? `Online stem lukt niet: ${errs.join('; ')}` : 'Er is geen aanbieder met een stem gekoppeld.');
  }

  /** Measures real speed so "fastest first" is based on this computer and connection. */
  async benchmark(provider: string, model: string): Promise<{ ttft: number; tps: number }> {
    const p = this.providers.get(provider); if (!p) throw new HttpError(404, 'Aanbieder niet gevonden.');
    if (provider === 'local') await this.local.start(model);
    const r = await p.chat(model, { messages: [{ role: 'user', content: 'Schrijf een verhaaltje van ongeveer tien zinnen over een robot die leert fietsen.' }], maxTokens: 160, temperature: 0.7, noThink: true });
    const tps = Math.max(0.1, r.completionTokens / Math.max(0.05, (r.ms - r.ttftMs) / 1000));
    this.db.run('INSERT OR REPLACE INTO benchmarks(provider,model,ts,ttft,tps,detail) VALUES(?,?,?,?,?,?)', provider, model, Date.now(), r.ttftMs, tps, JSON.stringify({ tokens: r.completionTokens, ms: r.ms }));
    this.bus.emit('models.changed', { provider });
    return { ttft: r.ttftMs, tps };
  }

  /** Which model each bot would use right now, for the overview screen. */
  async botPlan(bots: { id: string; kind: TaskKind; tools: boolean; minQuality?: number }[]): Promise<Record<string, { model: string; provider: string; providerName: string; local: boolean; why: string[] } | null>> {
    const out: Record<string, any> = {};
    for (const b of bots) {
      const top = (await this.rank(b.kind, { tools: b.tools, vision: false, tokens: 2500 }, { agent: b.id, minQuality: b.minQuality })).find((c) => !this.cooling(c.m));
      out[b.id] = top ? { model: top.m.id, label: top.m.label, provider: top.m.provider, providerName: this.providers.get(top.m.provider)?.name, local: top.m.local, why: top.why } : null;
    }
    return out;
  }
}

/** For models without native tool calling: explain the tools in text and ask for one JSON call at a time. */
export function textTools(messages: Msg[], tools: ToolSpec[]): Msg[] {
  const spec = tools.map((t) => `- ${t.name}: ${t.description} Argumenten: ${JSON.stringify(t.parameters.properties ?? {})}${t.parameters.required?.length ? ` (verplicht: ${t.parameters.required.join(', ')})` : ''}`).join('\n');
  const how = `\n\nJe kunt deze tools gebruiken:\n${spec}\n\nWil je een tool gebruiken, antwoord dan met alleen: {"tool":"naam","args":{...}}\nAnders antwoord je gewoon in tekst.`;
  const out: Msg[] = [];
  let sys = false;
  for (const m of messages) {
    if (m.role === 'system' && !sys) { sys = true; out.push({ role: 'system', content: textOf(m.content) + how }); }
    else if (m.role === 'assistant' && m.toolCalls?.length) out.push({ role: 'assistant', content: m.toolCalls.map((c) => `{"tool":"${c.name}","args":${c.args}}`).join('\n') });
    else if (m.role === 'tool') out.push({ role: 'user', content: `Resultaat van ${m.name ?? 'tool'}:\n${textOf(m.content)}` });
    else out.push(m);
  }
  if (!sys) out.unshift({ role: 'system', content: how.trim() });
  return out;
}

/** Some models write a tool call as text. Accept it when the name is one of the offered tools. */
export function rescueToolCall(text: string, tools: ToolSpec[]): { call: { id: string; name: string; args: string }; rest: string } | null {
  if (!/[{<]/.test(text)) return null;
  const j = extractJson<any>(text), v = Array.isArray(j) ? j[0] : j;
  if (!isObj(v)) return null;
  const name = v.tool ?? v.name ?? v.function?.name ?? v.function, args = v.args ?? v.arguments ?? v.parameters ?? v.function?.arguments ?? {};
  if (typeof name !== 'string' || !tools.some((t) => t.name === name)) return null;
  // A sentence around the call is kept as text; an example inside a long explanation is not a call.
  const rest = text.replace(/```[\s\S]*?```|<tool_call>[\s\S]*?(<\/tool_call>|$)|\{[\s\S]*\}/g, '').trim();
  if (rest.length > 600) return null;
  return { call: { id: id('call', 10), name, args: typeof args === 'string' ? args : JSON.stringify(args) }, rest };
}
