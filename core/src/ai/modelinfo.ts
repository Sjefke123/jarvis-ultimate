import type { ModelInfo } from './types.ts';

/** Families that are clearly stronger or weaker than their size suggests. First match wins; values are for the largest member. */
const FAMILIES: [RegExp, number][] = [
  [/claude.*(opus|fable)|gpt-5(?!.*(mini|nano))|gemini-3.*pro|gemini-2\.5-pro|grok-4|deepseek-(v4|r2)/i, 96],
  [/claude.*sonnet|gpt-4\.1(?!.*(mini|nano))|o[34](?!.*mini)|deepseek-(v3|r1)(?!.*distill)|kimi-k2|glm-(5|4\.[67])(?!.*flash)|qwen3(\.\d)?-(max|coder-plus|235|397|480)|minimax-m2/i, 90],
  [/gpt-oss-120b|llama-4-maverick|mistral-large|command-a|nemotron.*(ultra|super)|qwen3.*-(122|80|110)b/i, 84],
  [/claude.*haiku|gemini.*flash(?!-lite)|gpt-4o(?!-mini)|gpt-5-mini|o4-mini|grok.*(mini|fast)|llama-3\.3-70b|glm.*flash|mistral-(medium|small)/i, 80],
  [/gemini.*flash-lite|gpt-4o-mini|gpt-4\.1-mini|gpt-5-nano|gpt-oss-20b|llama-4-scout|devstral|codestral/i, 73],
];
const EMBED = /embed|bge|e5-|gte-|minilm|nomic/i;
const NOT_CHAT = /embed|bge|e5-|gte-|minilm|nomic|whisper|tts|speech|audio|transcri|image|flux|stable-diffusion|sdxl|dall-e|veo|video|rerank|guard|moderation|ocr|imagen|lyria/i;

/** Parameter count in billions, read from names such as `qwen3-0.6b`, `gemma-3-270m` or `llama3.2:1b`. */
export function paramsFromName(name: string): number | undefined {
  const moe = /(\d+(?:\.\d+)?)b-a(\d+(?:\.\d+)?)b/i.exec(name);
  if (moe) return +moe[1];
  const b = /(?:^|[-_:/ .e])(\d+(?:\.\d+)?)\s?b(?![a-z0-9])/i.exec(name);
  if (b) return +b[1];
  const m = /(?:^|[-_:/ ])(\d+)\s?m(?![a-z0-9])/i.exec(name);
  return m ? +m[1] / 1000 : undefined;
}

export function qualityOf(name: string, params?: number): number {
  for (const [re, q] of FAMILIES) if (re.test(name)) return q;
  const p = params ?? paramsFromName(name);
  if (p === undefined) return 60;
  // Roughly logarithmic: 0.3B -> 18, 1B -> 33, 4B -> 51, 8B -> 60, 30B -> 74, 70B -> 81.
  let q = 33 + 26 * Math.log10(p) + (p < 1 ? -4 : 0) + (p >= 4 ? 2 : 0);
  if (/qwen3|gemma-?[34]|lfm2|granite-4|phi-4|smollm3|ministral|llama-?3\.[23]/i.test(name)) q += 4;
  if (/smollm2|tinyllama|qwen1|qwen2(?!\.5)|llama-?2|gemma-?1|phi-?2/i.test(name)) q -= 6;
  return Math.round(Math.max(8, Math.min(92, q)));
}

export function describeModel(id: string, provider: string, local: boolean, extra: Partial<ModelInfo> = {}): ModelInfo {
  const params = extra.params ?? paramsFromName(id);
  const embed = EMBED.test(id);
  const reasoning = /(^|[-_/])(r1|o[1345]|qwq|magistral)|think|reason|qwen3|gpt-oss|gpt-5|gemini-(2\.5|3)|deepseek-(r|v4)|glm-(4\.[5-9]|5)|nemotron|claude.*(opus|sonnet|fable)/i.test(id);
  return {
    id, provider, local, params, quality: qualityOf(id, params),
    caps: {
      embed, chat: !NOT_CHAT.test(id),
      vision: /vision|[-_]vl|vl[-_:]|gemini|gpt-4o|gpt-4\.1|gpt-5|claude|llava|pixtral|gemma-?(3-(4|12|27)|3n|4)|gemma3:(4|12|27)|qwen3\.5|llama-4|minicpm-v|moondream|glm.*v|mistral-(small-3|medium)/i.test(id),
      reasoning, code: /code|coder|devstral|codestral|claude|gpt-|gemini|deepseek|qwen|glm|kimi|minimax/i.test(id),
      tools: !/gemma-?[12](?!\d)|tinyllama|llama-?2|phi-?[23]|base$|r1.*distill|smollm2-135|270m(?!.*function)/i.test(id),
    },
    ...extra,
  };
}
