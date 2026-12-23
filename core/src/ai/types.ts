export type Part = { type: 'text'; text: string } | { type: 'image_url'; image_url: { url: string } };
export interface ToolCall { id: string; name: string; args: string }
export interface Msg { role: 'system' | 'user' | 'assistant' | 'tool'; content: string | Part[]; toolCalls?: ToolCall[]; toolCallId?: string; name?: string }
export interface ToolSpec { name: string; description: string; parameters: Record<string, any> }

/** What the work asks of a model. Learned speed and quality are kept per kind. */
export type TaskKind = 'chat' | 'simple' | 'code' | 'reasoning' | 'vision' | 'agent' | 'extract' | 'long';

export interface ChatRequest {
  messages: Msg[]; tools?: ToolSpec[]; toolChoice?: 'auto' | 'required' | 'none'; temperature?: number; maxTokens?: number;
  json?: boolean; signal?: AbortSignal; onDelta?: (text: string) => void; onReasoning?: (text: string) => void; timeoutMs?: number;
  /** Ask reasoning models to answer directly; used for short and structured work. */
  noThink?: boolean;
}
export interface ChatResult { text: string; reasoning: string; toolCalls: ToolCall[]; finish: string; promptTokens: number; completionTokens: number; ttftMs: number; ms: number; via?: string }

export interface ModelInfo {
  id: string; provider: string; local: boolean; ctx?: number; params?: number; sizeBytes?: number;
  caps: { tools: boolean; vision: boolean; reasoning: boolean; code: boolean; embed: boolean; chat: boolean };
  /** 0-100 estimate based on family and size; feedback shifts the outcome, not this number. */
  quality: number; free?: boolean; ready?: boolean; label?: string; virtual?: boolean;
}

export type FailKind = 'auth' | 'credit' | 'rate' | 'context' | 'server' | 'network' | 'timeout' | 'bad_request' | 'no_model' | 'tools' | 'aborted' | 'empty';
export class AiError extends Error {
  kind: FailKind; retryAfter: number; status: number;
  constructor(kind: FailKind, message: string, status = 0, retryAfter = 0) { super(message); this.kind = kind; this.status = status; this.retryAfter = retryAfter; }
}

export interface Provider {
  id: string; type: string; name: string; local: boolean;
  models(signal?: AbortSignal): Promise<ModelInfo[]>;
  chat(model: string, req: ChatRequest): Promise<ChatResult>;
  embed?(model: string, texts: string[], signal?: AbortSignal): Promise<number[][]>;
  transcribe?(wav: Uint8Array, opt: { model?: string; language?: string; signal?: AbortSignal }): Promise<string>;
  speak?(text: string, opt: { model?: string; voice?: string; speed?: number; signal?: AbortSignal }): Promise<{ audio: Buffer; type: string }>;
}

export const textOf = (c: Msg['content']): string => (typeof c === 'string' ? c : c.map((p) => (p.type === 'text' ? p.text : '[afbeelding]')).join('\n'));
