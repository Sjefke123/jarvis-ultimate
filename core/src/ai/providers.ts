import { AiError, type ChatRequest, type ChatResult, type ModelInfo, type Msg, type Provider, type ToolCall } from './types.ts';
import { describeModel } from './modelinfo.ts';
import { errMsg, estimateTokens, id, stripThink } from '../lib/util.ts';
import { textOf } from './types.ts';

export interface ProviderPreset { type: string; name: string; baseUrl: string; keyUrl?: string; free: boolean; nl: string; en: string; needsKey: boolean }
/** Choices for "add provider". Every entry except Ollama speaks the OpenAI wire format. */
export const PRESETS: ProviderPreset[] = [
  { type: 'freellmapi', name: 'FreeLLMAPI', baseUrl: 'http://127.0.0.1:3001/v1', free: true, needsKey: true, keyUrl: 'https://github.com/tashfeenahmed/freellmapi', nl: 'Je eigen poort naar tientallen gratis AI-aanbieders, met automatische overstap', en: 'Your own gateway to dozens of free AI providers with automatic failover' },
  { type: 'openai', name: 'OpenRouter', baseUrl: 'https://openrouter.ai/api/v1', free: true, needsKey: true, keyUrl: 'https://openrouter.ai/keys', nl: 'Veel modellen met één sleutel, ook gratis modellen', en: 'Many models with one key, including free ones' },
  { type: 'openai', name: 'Google Gemini', baseUrl: 'https://generativelanguage.googleapis.com/v1beta/openai', free: true, needsKey: true, keyUrl: 'https://aistudio.google.com/apikey', nl: 'Gratis sleutel met je Google-account', en: 'Free key with your Google account' },
  { type: 'openai', name: 'Groq', baseUrl: 'https://api.groq.com/openai/v1', free: true, needsKey: true, keyUrl: 'https://console.groq.com/keys', nl: 'Zeer snel, gratis niveau, ook spraakherkenning', en: 'Very fast, free tier, also speech recognition' },
  { type: 'openai', name: 'Cerebras', baseUrl: 'https://api.cerebras.ai/v1', free: true, needsKey: true, keyUrl: 'https://cloud.cerebras.ai', nl: 'Zeer snel, gratis niveau', en: 'Very fast, free tier' },
  { type: 'openai', name: 'Mistral', baseUrl: 'https://api.mistral.ai/v1', free: true, needsKey: true, keyUrl: 'https://console.mistral.ai/api-keys', nl: 'Europees, gratis niveau', en: 'European, free tier' },
  { type: 'openai', name: 'OpenAI', baseUrl: 'https://api.openai.com/v1', free: false, needsKey: true, keyUrl: 'https://platform.openai.com/api-keys', nl: 'Betaald per gebruik', en: 'Pay per use' },
  { type: 'openai', name: 'Anthropic Claude', baseUrl: 'https://api.anthropic.com/v1', free: false, needsKey: true, keyUrl: 'https://console.anthropic.com/settings/keys', nl: 'Betaald per gebruik', en: 'Pay per use' },
  { type: 'openai', name: 'DeepSeek', baseUrl: 'https://api.deepseek.com/v1', free: false, needsKey: true, keyUrl: 'https://platform.deepseek.com/api_keys', nl: 'Betaald, goedkoop', en: 'Paid, low cost' },
  { type: 'ollama', name: 'Ollama', baseUrl: 'http://127.0.0.1:11434', free: true, needsKey: false, keyUrl: 'https://ollama.com/download', nl: 'Lokale modellen op deze computer of je server', en: 'Local models on this computer or your server' },
  { type: 'openai', name: 'LM Studio', baseUrl: 'http://127.0.0.1:1234/v1', free: true, needsKey: false, nl: 'Lokale modellen via LM Studio', en: 'Local models through LM Studio' },
  { type: 'openai', name: 'llama.cpp-server', baseUrl: 'http://127.0.0.1:8080/v1', free: true, needsKey: false, nl: 'Een llama-server die je zelf draait', en: 'A llama-server you run yourself' },
  { type: 'openai', name: 'Eigen adres', baseUrl: '', free: false, needsKey: false, nl: 'Elke andere OpenAI-compatibele API', en: 'Any other OpenAI-compatible API' },
];

const isLocalUrl = (u: string): boolean => { try { const h = new URL(u).hostname; return h === 'localhost' || h === '::1' || h === '[::1]' || h.startsWith('127.'); } catch { return false; } };

export function classify(status: number, body: string, retryAfter: string | null): AiError {
  let msg = body.slice(0, 600);
  try { const j = JSON.parse(body); const e = Array.isArray(j) ? j[0]?.error : j.error; msg = (typeof e === 'string' ? e : e?.message) ?? j.message ?? msg; } catch { /* plain text */ }
  const ra = retryAfter ? (/^\d+$/.test(retryAfter) ? +retryAfter : Math.max(0, (Date.parse(retryAfter) - Date.now()) / 1000)) : 0;
  const m = msg.toLowerCase();
  if (status === 401 || status === 403) return new AiError('auth', `Sleutel geweigerd (${status}): ${msg}`, status);
  if (status === 402 || /insufficient.*(credit|quota|balance|funds)|exceeded your current quota|billing/.test(m)) return new AiError('credit', `Geen tegoed: ${msg}`, status, 3600);
  if (status === 429) return new AiError('rate', `Limiet bereikt: ${msg}`, status, ra || 60);
  if (/context.{0,20}(length|window|size)|too many tokens|maximum.*tokens|exceed.*context|prompt is too long/.test(m) || status === 413) return new AiError('context', `Te veel tekst voor dit model: ${msg}`, status);
  if (/tool|function.?call/.test(m) && /(not|does(n't| not)) support|unsupported|no endpoints found that support/.test(m)) return new AiError('tools', `Dit model kan geen tools gebruiken: ${msg}`, status);
  if (status === 404 || /model.{0,40}(not found|does not exist|not available)/.test(m)) return new AiError('no_model', `Model niet gevonden: ${msg}`, status);
  if (status >= 500) return new AiError('server', `Storing bij de aanbieder (${status}): ${msg}`, status, ra || 20);
  return new AiError('bad_request', `Aanvraag geweigerd (${status}): ${msg}`, status);
}

export function wrapNetwork(e: unknown, req: { signal?: AbortSignal }, what: string): AiError {
  if (e instanceof AiError) return e;
  if (req.signal?.aborted) return new AiError('aborted', 'Afgebroken');
  const cause = (e as any)?.cause, code = cause?.code ?? (e as any)?.code ?? '';
  if ((e as any)?.name === 'TimeoutError') return new AiError('timeout', `${what} antwoordt niet op tijd`, 0, 30);
  if (code === 'ECONNREFUSED') return new AiError('network', `${what} is niet bereikbaar (draait het programma?)`, 0, 30);
  if (code === 'ENOTFOUND' || code === 'EAI_AGAIN') return new AiError('network', `Geen verbinding met ${what} (internet of adres)`, 0, 30);
  return new AiError('network', `Verbinding met ${what} mislukt: ${cause ? errMsg(cause) : errMsg(e)}`, 0, 30);
}

/** Aborts when nothing arrives for `idleMs`; the clock restarts with every byte so long answers are fine. */
export function idleSignal(outer: AbortSignal | undefined, firstMs: number, idleMs: number): { signal: AbortSignal; touch(): void; done(): void } {
  const ac = new AbortController();
  let t = setTimeout(() => ac.abort(new DOMException('timeout', 'TimeoutError')), firstMs);
  return {
    signal: outer ? AbortSignal.any([outer, ac.signal]) : ac.signal,
    touch() { clearTimeout(t); t = setTimeout(() => ac.abort(new DOMException('timeout', 'TimeoutError')), idleMs); },
    done() { clearTimeout(t); },
  };
}

/** Splits visible text from `<think>` blocks while streaming. */
export class ThinkFilter {
  private inThink = false; private buf = '';
  reasoning = ''; text = '';
  private onText?: (s: string) => void; private onThink?: (s: string) => void;
  constructor(onText?: (s: string) => void, onThink?: (s: string) => void) { this.onText = onText; this.onThink = onThink; }
  push(s: string): void {
    this.buf += s;
    for (;;) {
      const tag = this.inThink ? '</think' : '<think', i = this.buf.toLowerCase().indexOf(tag);
      if (i >= 0) {
        const end = this.buf.indexOf('>', i);
        this.out(this.buf.slice(0, i));
        if (end < 0) { this.buf = this.buf.slice(i); return; }
        this.buf = this.buf.slice(end + 1); this.inThink = !this.inThink; continue;
      }
      // Keep a possible start of a tag for the next chunk.
      let keep = 0;
      for (let k = Math.min(tag.length - 1, this.buf.length); k > 0; k--) if (tag.startsWith(this.buf.slice(-k).toLowerCase())) { keep = k; break; }
      this.out(this.buf.slice(0, this.buf.length - keep)); this.buf = keep ? this.buf.slice(-keep) : '';
      return;
    }
  }
  private out(s: string): void {
    if (!s) return;
    if (this.inThink) { this.reasoning += s; this.onThink?.(s); return; }
    if (!this.text) { s = s.replace(/^\s+/, ''); if (!s) return; }
    this.text += s; this.onText?.(s);
  }
  finish(): void { if (this.buf && !this.buf.startsWith('<')) this.out(this.buf); this.buf = ''; }
}

export class OpenAiProvider implements Provider {
  id: string; type: string; name: string; local: boolean;
  private base: string; private key: string; private options: Record<string, any>;

  constructor(cfg: { id: string; type: string; name: string; baseUrl: string; key: string; options?: Record<string, any> }) {
    this.id = cfg.id; this.type = cfg.type; this.name = cfg.name; this.base = cfg.baseUrl.replace(/\/+$/, ''); this.key = cfg.key; this.options = cfg.options ?? {};
    // An address on this computer proves nothing: a gateway here still sends the work to online providers. See verifyLocal().
    this.local = this.options.local === true;
  }
  /** Only programs that are known to run the model themselves count as local. Everything else is shown as online. */
  private async verifyLocal(): Promise<void> {
    if (this.local || this.type === 'freellmapi' || !isLocalUrl(this.base)) return;
    const root = this.base.replace(/\/v1$/, ''), get = async (p: string): Promise<any> => { try { const r = await fetch(root + p, { headers: this.headers(false), signal: AbortSignal.timeout(2500) }); return r.ok ? await r.json() : null; } catch { return null; } };
    const props = await get('/props'); if (props?.default_generation_settings || props?.model_path) { this.local = true; return; }
    const lm = await get('/api/v0/models'); if (Array.isArray(lm?.data) && lm.data.some((m: any) => m.compatibility_type || m.arch)) this.local = true;
  }
  private headers(json = true): Record<string, string> {
    return { ...(json ? { 'content-type': 'application/json' } : {}), ...(this.key ? { authorization: `Bearer ${this.key}` } : {}), ...(/openrouter/.test(this.base) ? { 'x-title': 'JARVIS' } : {}), ...this.options.headers };
  }

  async models(signal?: AbortSignal): Promise<ModelInfo[]> {
    let res: Response;
    try { res = await fetch(`${this.base}/models${this.type === 'freellmapi' ? '?execution_status=ready' : ''}`, { headers: this.headers(false), signal: signal ?? AbortSignal.timeout(12_000) }); } catch (e) { throw wrapNetwork(e, { signal }, this.name); }
    if (!res.ok) throw classify(res.status, await res.text(), res.headers.get('retry-after'));
    const j: any = await res.json(), rows: any[] = Array.isArray(j) ? j : j.data ?? j.models ?? [];
    await this.verifyLocal();
    const out: ModelInfo[] = [];
    for (const r of rows) {
      const mid = String(r.id ?? r.name ?? '').replace(/^models\//, '');
      if (!mid) continue;
      const m = describeModel(mid, this.id, this.local, { ctx: r.context_length ?? r.context_window ?? r.max_model_len ?? r.meta?.n_ctx ?? undefined });
      if (this.type === 'freellmapi') {
        if (/^claude-/.test(mid) && r.owned_by !== 'anthropic') continue; // aliases that route like `auto`
        m.free = true; m.ready = r.execution_status ? r.execution_status === 'ready' : true;
        if (/^(auto|fusion)/.test(mid)) { m.virtual = true; m.caps = { ...m.caps, tools: true, vision: true, code: true, reasoning: true, chat: mid !== 'fusion' }; m.quality = 82; }
      }
      if (r.pricing) m.free = Number(r.pricing.prompt) === 0 && Number(r.pricing.completion) === 0;
      if (Array.isArray(r.supported_parameters)) m.caps.tools = r.supported_parameters.includes('tools');
      if (r.architecture?.input_modalities) m.caps.vision = r.architecture.input_modalities.includes('image');
      if (r.meta?.n_params) { m.params = r.meta.n_params / 1e9; m.sizeBytes = r.meta.size; }
      out.push(m);
    }
    if (this.type === 'freellmapi') {
      // Strategies are accepted by the gateway but not always listed.
      const has = new Set(out.map((m) => m.id));
      const auto = (mid: string, quality: number, label: string): void => { if (!has.has(mid)) out.unshift({ ...describeModel(mid, this.id, false), quality, label, free: true, ready: true, virtual: true, caps: { tools: true, vision: true, reasoning: true, code: true, embed: false, chat: true } }); };
      if (out.some((m) => m.ready && m.caps.chat)) { auto('auto:fast', 70, 'Snelste gratis model'); auto('auto:smart', 90, 'Slimste gratis model'); auto('auto', 82, 'Automatisch (gateway kiest)'); }
    }
    return out;
  }

  private body(model: string, req: ChatRequest, stream: boolean): Record<string, any> {
    const b: Record<string, any> = {
      model, stream,
      messages: req.messages.map((m) => ({
        role: m.role, content: m.content,
        ...(m.toolCalls?.length ? { tool_calls: m.toolCalls.map((t) => ({ id: t.id, type: 'function', function: { name: t.name, arguments: t.args } })) } : {}),
        ...(m.toolCallId ? { tool_call_id: m.toolCallId } : {}),
      })),
    };
    if (req.temperature !== undefined && !/(^|\/)(o[1345]|gpt-5)/.test(model)) b.temperature = req.temperature;
    if (req.maxTokens) b[/api\.openai\.com/.test(this.base) ? 'max_completion_tokens' : 'max_tokens'] = req.maxTokens;
    if (req.json) b.response_format = { type: 'json_object' };
    if (req.tools?.length) { b.tools = req.tools.map((t) => ({ type: 'function', function: t })); if (req.toolChoice) b.tool_choice = req.toolChoice; }
    if (stream) b.stream_options = { include_usage: true };
    if (req.noThink && this.options.engine === 'llama.cpp') b.chat_template_kwargs = { enable_thinking: false };
    return b;
  }

  async chat(model: string, req: ChatRequest): Promise<ChatResult> {
    const t0 = performance.now();
    const idle = idleSignal(req.signal, req.timeoutMs ?? (this.local ? 300_000 : 90_000), 60_000);
    try {
      const send = (b: any) => fetch(`${this.base}/chat/completions`, { method: 'POST', headers: this.headers(), body: JSON.stringify(b), signal: idle.signal });
      let body = this.body(model, req, true);
      let res = await send(body);
      if (res.status === 400) {
        // Some servers reject optional fields; retry once without them before giving up.
        const t = await res.text();
        if (/stream_options|response_format|temperature|tool_choice|json_object/.test(t)) { const { stream_options, response_format, temperature, tool_choice, ...rest } = body; body = rest; res = await send(body); } else throw classify(400, t, null);
      }
      if (!res.ok) throw classify(res.status, await res.text(), res.headers.get('retry-after'));
      const via = res.headers.get('x-routed-via') ?? undefined;
      const f = new ThinkFilter(req.onDelta, req.onReasoning);
      const calls = new Map<number, ToolCall>();
      let ttft = 0, finish = '', pt = 0, ct = 0, extraReasoning = '';
      const take = (j: any): void => {
        if (j.error) throw classify(j.error.code && Number(j.error.code) >= 400 ? Number(j.error.code) : 500, JSON.stringify(j), null);
        if (j.usage) { pt = j.usage.prompt_tokens ?? pt; ct = j.usage.completion_tokens ?? ct; }
        const c = j.choices?.[0]; if (!c) return;
        const d = c.delta ?? c.message ?? {};
        const r = d.reasoning_content ?? d.reasoning;
        if (typeof r === 'string' && r) { ttft ||= performance.now() - t0; extraReasoning += r; req.onReasoning?.(r); }
        const content = typeof d.content === 'string' ? d.content : Array.isArray(d.content) ? d.content.map((x: any) => x.text ?? '').join('') : '';
        if (content) { ttft ||= performance.now() - t0; f.push(content); }
        for (const tc of d.tool_calls ?? []) {
          ttft ||= performance.now() - t0;
          const i = tc.index ?? calls.size, cur = calls.get(i) ?? { id: '', name: '', args: '' };
          if (tc.id) cur.id = tc.id;
          if (tc.function?.name) cur.name = cur.name && tc.function.name !== cur.name ? cur.name + tc.function.name : tc.function.name;
          if (tc.function?.arguments) cur.args += typeof tc.function.arguments === 'string' ? tc.function.arguments : JSON.stringify(tc.function.arguments);
          calls.set(i, cur);
        }
        if (c.finish_reason) finish = c.finish_reason;
      };
      if ((res.headers.get('content-type') ?? '').includes('application/json')) take(await res.json());
      else {
        const dec = new TextDecoder(); let buf = '';
        for await (const chunk of res.body as any) {
          idle.touch(); buf += dec.decode(chunk, { stream: true });
          let i: number;
          while ((i = buf.indexOf('\n')) >= 0) {
            const line = buf.slice(0, i).trim(); buf = buf.slice(i + 1);
            if (!line.startsWith('data:')) continue;
            const data = line.slice(5).trim();
            if (data === '[DONE]' || !data) continue;
            let j: any; try { j = JSON.parse(data); } catch { continue; }
            take(j);
          }
        }
      }
      f.finish();
      const toolCalls = [...calls.values()].filter((c) => c.name).map((c) => ({ ...c, id: c.id || id('call', 10), args: c.args || '{}' }));
      if (!f.text && !toolCalls.length && !(f.reasoning || extraReasoning)) throw new AiError('empty', `${this.name} gaf een leeg antwoord`);
      return { text: f.text.trimEnd(), reasoning: extraReasoning + f.reasoning, toolCalls, finish, promptTokens: pt || estimateTokens(req.messages.map((m) => textOf(m.content)).join('')), completionTokens: ct || estimateTokens(f.text), ttftMs: ttft, ms: performance.now() - t0, via };
    } catch (e) { throw wrapNetwork(e, req, this.name); } finally { idle.done(); }
  }

  async embed(model: string, texts: string[], signal?: AbortSignal): Promise<number[][]> {
    const res = await fetch(`${this.base}/embeddings`, { method: 'POST', headers: this.headers(), body: JSON.stringify({ model, input: texts }), signal: signal ?? AbortSignal.timeout(60_000) }).catch((e) => { throw wrapNetwork(e, { signal }, this.name); });
    if (!res.ok) throw classify(res.status, await res.text(), res.headers.get('retry-after'));
    const j: any = await res.json();
    return (j.data as any[]).sort((a, b) => a.index - b.index).map((d) => d.embedding);
  }

  async transcribe(wav: Uint8Array, opt: { model?: string; language?: string; signal?: AbortSignal }): Promise<string> {
    const form = new FormData();
    form.append('file', new Blob([wav as any], { type: 'audio/wav' }), 'spraak.wav');
    form.append('model', opt.model || this.options.sttModel || (/groq/.test(this.base) ? 'whisper-large-v3-turbo' : this.type === 'freellmapi' ? 'auto' : 'whisper-1'));
    if (opt.language) form.append('language', opt.language);
    const res = await fetch(`${this.base}/audio/transcriptions`, { method: 'POST', headers: this.headers(false), body: form, signal: opt.signal ?? AbortSignal.timeout(60_000) }).catch((e) => { throw wrapNetwork(e, opt, this.name); });
    if (!res.ok) throw classify(res.status, await res.text(), res.headers.get('retry-after'));
    const j: any = await res.json();
    return String(j.text ?? '').trim();
  }

  async speak(text: string, opt: { model?: string; voice?: string; speed?: number; signal?: AbortSignal }): Promise<{ audio: Buffer; type: string }> {
    const res = await fetch(`${this.base}/audio/speech`, { method: 'POST', headers: this.headers(), body: JSON.stringify({ model: opt.model || this.options.ttsModel || (this.type === 'freellmapi' ? 'auto' : 'gpt-4o-mini-tts'), voice: opt.voice || this.options.ttsVoice || 'alloy', input: text, speed: opt.speed ?? 1, response_format: 'mp3' }), signal: opt.signal ?? AbortSignal.timeout(60_000) }).catch((e) => { throw wrapNetwork(e, opt, this.name); });
    if (!res.ok) throw classify(res.status, await res.text(), res.headers.get('retry-after'));
    return { audio: Buffer.from(await res.arrayBuffer()), type: res.headers.get('content-type')?.split(';')[0] ?? 'audio/mpeg' };
  }
}

/** Ollama through its own API, so context size, model downloads and unloading can be controlled. */
export class OllamaProvider implements Provider {
  id: string; type = 'ollama'; name: string; local: boolean;
  readonly base: string; private key: string; private options: Record<string, any>;
  private info = new Map<string, Partial<ModelInfo>>();

  constructor(cfg: { id: string; name: string; baseUrl: string; key?: string; options?: Record<string, any> }) {
    this.id = cfg.id; this.name = cfg.name; this.base = cfg.baseUrl.replace(/\/+$/, '').replace(/\/v1$/, ''); this.key = cfg.key ?? ''; this.options = cfg.options ?? {};
    this.local = isLocalUrl(this.base);
  }
  private headers(): Record<string, string> { return { 'content-type': 'application/json', ...(this.key ? { authorization: `Bearer ${this.key}` } : {}) }; }
  private async call(path: string, body?: unknown, signal?: AbortSignal): Promise<Response> {
    try {
      const res = await fetch(this.base + path, { method: body ? 'POST' : 'GET', headers: this.headers(), body: body ? JSON.stringify(body) : undefined, signal });
      if (!res.ok) throw classify(res.status, await res.text(), null);
      return res;
    } catch (e) { throw wrapNetwork(e, { signal }, this.name); }
  }

  async models(signal?: AbortSignal): Promise<ModelInfo[]> {
    const j: any = await (await this.call('/api/tags', undefined, signal ?? AbortSignal.timeout(6000))).json();
    return Promise.all((j.models as any[]).map(async (m) => {
      if (!this.info.has(m.digest)) {
        const params = /([\d.]+)\s*([BM])/i.exec(m.details?.parameter_size ?? '');
        const extra: Partial<ModelInfo> = { sizeBytes: m.size, params: params ? +params[1] / (params[2].toUpperCase() === 'M' ? 1000 : 1) : undefined };
        try {
          const s: any = await (await this.call('/api/show', { model: m.name }, AbortSignal.timeout(5000))).json();
          const ctxKey = Object.keys(s.model_info ?? {}).find((k) => k.endsWith('.context_length'));
          if (ctxKey) extra.ctx = s.model_info[ctxKey];
          if (Array.isArray(s.capabilities)) { const c = s.capabilities as string[]; const d = describeModel(m.name, this.id, this.local, extra); extra.caps = { ...d.caps, tools: c.includes('tools'), vision: c.includes('vision'), embed: c.includes('embedding'), chat: c.includes('completion'), reasoning: c.includes('thinking') }; }
        } catch { /* older Ollama without details */ }
        this.info.set(m.digest, extra);
      }
      // Ollama can also pass work on to its cloud; those models are not local.
      const cloud = !!(m.remote_host || m.remote_model) || /[-:]cloud$/.test(m.name);
      return describeModel(m.name, this.id, this.local && !cloud, { ...this.info.get(m.digest), free: true, ready: true });
    }));
  }

  async chat(model: string, req: ChatRequest): Promise<ChatResult> {
    const t0 = performance.now(), idle = idleSignal(req.signal, req.timeoutMs ?? 300_000, 90_000);
    try {
      const chars = req.messages.reduce((n, m) => n + textOf(m.content).length, 0) + JSON.stringify(req.tools ?? []).length;
      const numCtx = this.options.numCtx ?? Math.min(32768, Math.max(4096, 2 ** Math.ceil(Math.log2(estimateTokens('x'.repeat(chars)) + (req.maxTokens ?? 1024) + 256))));
      const body = {
        model, stream: true, keep_alive: this.options.keepAlive ?? '10m', ...(req.json ? { format: 'json' } : {}), ...(req.noThink ? { think: false } : {}),
        options: { num_ctx: numCtx, ...(req.temperature !== undefined ? { temperature: req.temperature } : {}), ...(req.maxTokens ? { num_predict: req.maxTokens } : {}) },
        messages: req.messages.map((m) => {
          const images = typeof m.content === 'string' ? [] : m.content.flatMap((p) => (p.type === 'image_url' ? [p.image_url.url.replace(/^data:[^,]+,/, '')] : []));
          return { role: m.role, content: typeof m.content === 'string' ? m.content : m.content.flatMap((p) => (p.type === 'text' ? [p.text] : [])).join('\n'), ...(images.length ? { images } : {}), ...(m.toolCalls?.length ? { tool_calls: m.toolCalls.map((t) => ({ function: { name: t.name, arguments: safe(t.args) } })) } : {}), ...(m.role === 'tool' && m.name ? { tool_name: m.name } : {}) };
        }),
        ...(req.tools?.length ? { tools: req.tools.map((t) => ({ type: 'function', function: t })) } : {}),
      };
      let res: Response;
      try { res = await this.call('/api/chat', body, idle.signal); } catch (e) {
        if (e instanceof AiError && req.noThink && /think/i.test(e.message)) { delete (body as any).think; res = await this.call('/api/chat', body, idle.signal); } else throw e;
      }
      const f = new ThinkFilter(req.onDelta, req.onReasoning), toolCalls: ToolCall[] = [], dec = new TextDecoder();
      let buf = '', ttft = 0, finish = '', pt = 0, ct = 0, reasoning = '';
      for await (const chunk of res.body as any) {
        idle.touch(); buf += dec.decode(chunk, { stream: true });
        let i: number;
        while ((i = buf.indexOf('\n')) >= 0) {
          const line = buf.slice(0, i).trim(); buf = buf.slice(i + 1); if (!line) continue;
          const j = JSON.parse(line);
          if (j.error) throw classify(500, JSON.stringify(j), null);
          if (j.message?.thinking) { ttft ||= performance.now() - t0; reasoning += j.message.thinking; req.onReasoning?.(j.message.thinking); }
          if (j.message?.content) { ttft ||= performance.now() - t0; f.push(j.message.content); }
          for (const tc of j.message?.tool_calls ?? []) toolCalls.push({ id: id('call', 10), name: tc.function.name, args: JSON.stringify(tc.function.arguments ?? {}) });
          if (j.done) { finish = j.done_reason ?? 'stop'; pt = j.prompt_eval_count ?? 0; ct = j.eval_count ?? 0; }
        }
      }
      f.finish();
      if (!f.text && !toolCalls.length && !(reasoning || f.reasoning)) throw new AiError('empty', `${this.name} gaf een leeg antwoord`);
      return { text: f.text.trimEnd(), reasoning: reasoning + f.reasoning, toolCalls, finish, promptTokens: pt, completionTokens: ct, ttftMs: ttft, ms: performance.now() - t0 };
    } catch (e) { throw wrapNetwork(e, req, this.name); } finally { idle.done(); }
  }

  async embed(model: string, texts: string[], signal?: AbortSignal): Promise<number[][]> { return ((await (await this.call('/api/embed', { model, input: texts }, signal ?? AbortSignal.timeout(60_000))).json()) as any).embeddings; }
  async pull(model: string, onProgress: (status: string, done: number, total: number) => void, signal?: AbortSignal): Promise<void> {
    const res = await this.call('/api/pull', { model, stream: true }, signal), dec = new TextDecoder(); let buf = '';
    for await (const chunk of res.body as any) {
      buf += dec.decode(chunk, { stream: true });
      let i: number;
      while ((i = buf.indexOf('\n')) >= 0) { const l = buf.slice(0, i).trim(); buf = buf.slice(i + 1); if (!l) continue; const j = JSON.parse(l); if (j.error) throw new AiError('no_model', j.error); onProgress(j.status ?? '', j.completed ?? 0, j.total ?? 0); }
    }
  }
  async remove(model: string): Promise<void> {
    const res = await fetch(`${this.base}/api/delete`, { method: 'DELETE', headers: this.headers(), body: JSON.stringify({ model }) }).catch((e) => { throw wrapNetwork(e, {}, this.name); });
    if (!res.ok) throw classify(res.status, await res.text(), null);
  }
  async unload(model: string): Promise<void> { await this.call('/api/generate', { model, keep_alive: 0 }).catch(() => undefined); }
}
const safe = (s: string): any => { try { return JSON.parse(s); } catch { return {}; } };
export const visible = (s: string): string => stripThink(s);
