import { createHash } from 'node:crypto';
import { createWriteStream, existsSync, mkdirSync, renameSync, rmSync, statSync, createReadStream, statfsSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fmtBytes } from '../lib/util.ts';
import { wrapNetwork } from './providers.ts';

/**
 * Local models worth offering. Exact files, sizes and checksums are looked up at the source when a download starts,
 * so a new upload never leaves a stale link here. `mb` is only used to decide what fits before downloading.
 */
export interface CatalogModel {
  id: string; name: string; mb: number; params: number; /** Billions of parameters active per token; decides speed. */ active: number;
  hub?: string; hf?: string; hfQuant?: string; tags: ('chat' | 'code' | 'tools' | 'vision' | 'embed' | 'reasoning')[]; quality: number; nl: string; en: string; phone?: boolean;
}
export const CATALOG: CatalogModel[] = [
  { id: 'qwen3.5-0.8b', name: 'Qwen3.5 0.8B', mb: 533, params: 0.8, active: 0.8, hub: 'ai/qwen3.5:0.8b-q4_K_M', hf: 'unsloth/Qwen3.5-0.8B-GGUF', tags: ['chat', 'tools', 'vision', 'reasoning'], quality: 40, nl: 'Heel snel, voor korte opdrachten en oude computers', en: 'Very fast, for short commands and old computers', phone: true },
  { id: 'lfm2.5-1.2b', name: 'LFM2.5 1.2B', mb: 731, params: 1.2, active: 1.2, hf: 'LiquidAI/LFM2.5-1.2B-Instruct-GGUF', tags: ['chat', 'tools'], quality: 42, nl: 'Zeer snel op telefoon en laptop, sterker in Engels dan Nederlands', en: 'Very fast on phones and laptops, stronger in English than Dutch', phone: true },
  { id: 'qwen3.5-2b', name: 'Qwen3.5 2B', mb: 1281, params: 2, active: 2, hub: 'ai/qwen3.5:2b-q4_K_M', hf: 'unsloth/Qwen3.5-2B-GGUF', tags: ['chat', 'tools', 'vision', 'reasoning', 'code'], quality: 50, nl: 'Beste keuze voor 4 GB werkgeheugen en moderne telefoons', en: 'Best choice for 4 GB of memory and modern phones', phone: true },
  { id: 'granite-4-micro', name: 'Granite 4.0 Micro 3B', mb: 1943, params: 3, active: 3, hub: 'ai/granite-4.0-micro:3B-Q4_K_M', tags: ['chat', 'tools'], quality: 49, nl: 'Betrouwbaar met tools, spreekt Nederlands', en: 'Reliable with tools, speaks Dutch' },
  { id: 'qwen3.5-4b', name: 'Qwen3.5 4B', mb: 2741, params: 4, active: 4, hub: 'ai/qwen3.5:4b-q4_K_M', hf: 'unsloth/Qwen3.5-4B-GGUF', tags: ['chat', 'tools', 'vision', 'reasoning', 'code'], quality: 58, nl: 'Sterke allrounder voor 8 GB werkgeheugen', en: 'Strong all-rounder for 8 GB of memory', phone: true },
  { id: 'gemma4-e2b', name: 'Gemma 4 E2B', mb: 3107, params: 2.3, active: 2.3, hub: 'ai/gemma4:e2b-q4_K_M', hf: 'ggml-org/gemma-4-E2B-it-GGUF', tags: ['chat', 'tools', 'vision'], quality: 57, nl: 'Goed Nederlands, begrijpt afbeeldingen', en: 'Good Dutch, understands images', phone: true },
  { id: 'gemma4-e4b', name: 'Gemma 4 E4B', mb: 4977, params: 4.5, active: 4.5, hub: 'ai/gemma4:e4b-q4_K_M', hf: 'ggml-org/gemma-4-E4B-it-GGUF', tags: ['chat', 'tools', 'vision', 'reasoning'], quality: 63, nl: 'Zeer goed Nederlands, voor 12 GB of meer', en: 'Very good Dutch, for 12 GB or more' },
  { id: 'lfm2.5-8b-a1b', name: 'LFM2.5 8B (1B actief)', mb: 5156, params: 8, active: 1.5, hub: 'ai/lfm2.5:8b-a1b-q4_K_M', tags: ['chat', 'tools'], quality: 58, nl: 'Snelheid van een klein model met de kennis van een groter model', en: 'Speed of a small model with the knowledge of a larger one' },
  { id: 'qwen3.5-9b', name: 'Qwen3.5 9B', mb: 5681, params: 9, active: 9, hub: 'ai/qwen3.5:9b-q4_K_M', hf: 'unsloth/Qwen3.5-9B-GGUF', tags: ['chat', 'tools', 'vision', 'reasoning', 'code'], quality: 68, nl: 'Slim en veelzijdig, het liefst met videokaart van 8 GB', en: 'Smart and versatile, ideally with an 8 GB graphics card' },
  { id: 'gemma4-12b', name: 'Gemma 4 12B', mb: 7122, params: 12, active: 12, hub: 'ai/gemma4:12b-q4_K_M', tags: ['chat', 'tools', 'vision', 'reasoning'], quality: 71, nl: 'Uitstekend Nederlands, videokaart van 12 GB aangeraden', en: 'Excellent Dutch, 12 GB graphics card recommended' },
  { id: 'gemma4-26b-a4b', name: 'Gemma 4 26B (4B actief)', mb: 16948, params: 26, active: 4, hub: 'ai/gemma4:26b-a4b-q4_K_M', tags: ['chat', 'tools', 'vision', 'reasoning', 'code'], quality: 79, nl: 'Topkwaliteit met goede snelheid, voor 32 GB werkgeheugen', en: 'Top quality at good speed, for 32 GB of memory' },
  { id: 'qwen3.6-35b-a3b', name: 'Qwen3.6 35B (3B actief)', mb: 22135, params: 35, active: 3, hub: 'ai/qwen3.6:35b-a3b-q4_K_M', tags: ['chat', 'tools', 'vision', 'reasoning', 'code'], quality: 82, nl: 'Beste lokale programmeur, voor 32 GB of meer', en: 'Best local coder, for 32 GB or more' },
  { id: 'qwen3-0.6b', name: 'Qwen3 0.6B', mb: 397, params: 0.6, active: 0.6, hub: 'ai/qwen3:0.6b-q4_K_M', tags: ['chat', 'tools', 'reasoning'], quality: 33, nl: 'Allersnelst en kleinst, voor simpele vragen', en: 'Fastest and smallest, for simple questions', phone: true },
  { id: 'gemma3-1b', name: 'Gemma 3 1B', mb: 806, params: 1, active: 1.0, hub: 'ai/gemma3:1b-q4_K_M', tags: ['chat'], quality: 43, nl: 'Snel en redelijk goed Nederlands, voor gesprekken', en: 'Fast with decent Dutch, for conversations', phone: true },
  { id: 'qwen3-1.7b', name: 'Qwen3 1.7B', mb: 1107, params: 1.7, active: 1.7, hub: 'ai/qwen3:1.7b-q4_K_M', tags: ['chat', 'tools', 'reasoning', 'code'], quality: 46, nl: 'Klein model dat goed met opdrachten omgaat', en: 'Small model that handles commands well', phone: true },
  { id: 'smollm3-3b', name: 'SmolLM3 3B', mb: 1915, params: 3, active: 3.0, hub: 'ai/smollm3:Q4_K_M', tags: ['chat', 'tools', 'reasoning'], quality: 49, nl: 'Open model, sterk in Engels en andere Europese talen', en: 'Open model, strong in English and other European languages', phone: true },
  { id: 'granite-4-h-micro', name: 'Granite 4.0 H Micro 3B', mb: 1943, params: 3, active: 3.0, hub: 'ai/granite-4.0-h-micro:3B-Q4_K_M', tags: ['chat', 'tools', 'code'], quality: 49, nl: 'Zuinig met geheugen bij lange teksten', en: 'Light on memory with long texts', phone: true },
  { id: 'llama3.2-3b', name: 'Llama 3.2 3B', mb: 2019, params: 3, active: 3.0, hub: 'ai/llama3.2:3B-Q4_K_M', tags: ['chat', 'tools'], quality: 48, nl: 'Bekend en stabiel model van Meta', en: 'Well-known, stable model by Meta', phone: true },
  { id: 'ministral3-3b', name: 'Ministral 3 3B', mb: 2147, params: 3, active: 3.0, hub: 'ai/ministral3:3B-Q4_K_M', tags: ['chat', 'tools'], quality: 53, nl: 'Europees model van Mistral, vlot in Nederlands', en: 'European model by Mistral, fluent in Dutch', phone: true },
  { id: 'gemma3-4b', name: 'Gemma 3 4B', mb: 2490, params: 4, active: 4.0, hub: 'ai/gemma3:4b-q4_K_M', tags: ['chat'], quality: 54, nl: 'Goed Nederlands en prettig in gesprekken', en: 'Good Dutch, pleasant in conversations', phone: true },
  { id: 'granite-4-h-tiny', name: 'Granite 4.0 H Tiny 7B (1B actief)', mb: 4231, params: 7, active: 1.2, hub: 'ai/granite-4.0-h-tiny:7B-Q4_K_M', tags: ['chat', 'tools', 'code'], quality: 55, nl: 'Snel door slim ontwerp, voor 8 GB of meer', en: 'Fast through clever design, for 8 GB or more', phone: true },
  { id: 'deepseek-r1-8b', name: 'DeepSeek R1 Distill 8B', mb: 4921, params: 8, active: 8.0, hub: 'ai/deepseek-r1-distill-llama:8B-Q4_K_M', tags: ['chat', 'reasoning', 'code'], quality: 60, nl: 'Denkt stap voor stap, sterk in rekenen', en: 'Thinks step by step, strong at maths' },
  { id: 'ministral3-8b', name: 'Ministral 3 8B', mb: 5199, params: 8, active: 8.0, hub: 'ai/ministral3:8B-Q4_K_M', tags: ['chat', 'tools'], quality: 64, nl: 'Europees model van Mistral met goed Nederlands', en: 'European model by Mistral with good Dutch' },
  { id: 'gpt-oss-20b', name: 'GPT-OSS 20B (3,6B actief)', mb: 11625, params: 20, active: 3.6, hub: 'ai/gpt-oss:20b-q4_K_M', tags: ['chat', 'tools', 'reasoning', 'code'], quality: 74, nl: 'Open model van OpenAI, snel voor zijn grootte, 16 GB of meer', en: 'Open model by OpenAI, fast for its size, 16 GB or more' },
  { id: 'devstral-24b', name: 'Devstral Small 24B', mb: 14549, params: 24, active: 24.0, hub: 'ai/devstral-small:24B', tags: ['chat', 'tools', 'code'], quality: 74, nl: 'Gemaakt voor programmeren, videokaart van 16 GB of meer', en: 'Made for coding, 16 GB graphics card or more' },
  { id: 'qwen3-coder-30b', name: 'Qwen3 Coder 30B (3B actief)', mb: 18557, params: 30, active: 3.3, hub: 'ai/qwen3-coder:30b-a3b-q4_K_M', tags: ['chat', 'tools', 'code'], quality: 78, nl: 'Sterke programmeur met goede snelheid, 24 GB of meer', en: 'Strong coder at good speed, 24 GB or more' },
  { id: 'embeddinggemma', name: 'EmbeddingGemma 300M', mb: 278, params: 0.3, active: 0.3, hub: 'ai/embeddinggemma:q4_0', hf: 'ggml-org/embeddinggemma-300M-GGUF', tags: ['embed'], quality: 60, nl: 'Alleen voor zoeken op betekenis in het geheugen', en: 'Only for searching memory by meaning' },
];

export interface RemoteFile { url: string; headers?: Record<string, string>; size: number; sha256: string | null; name: string }
export interface ResolvedModel { files: RemoteFile[]; source: string }

const getJson = async (url: string, headers: Record<string, string> = {}, signal?: AbortSignal): Promise<any> => {
  let r: Response;
  try { r = await fetch(url, { headers, signal: signal ?? AbortSignal.timeout(20_000) }); } catch (e) { throw wrapNetwork(e, { signal }, new URL(url).hostname); }
  if (!r.ok) throw new Error(`${new URL(url).hostname} gaf fout ${r.status}`);
  return r.json();
};

/** Docker Hub publishes GGUF models under `ai/`; the layer digest doubles as checksum. */
export async function resolveHub(ref: string, signal?: AbortSignal): Promise<ResolvedModel> {
  const [repo, tag = 'latest'] = ref.split(':');
  const tok = (await getJson(`https://auth.docker.io/token?service=registry.docker.io&scope=repository:${repo}:pull`, {}, signal)).token;
  const h = { authorization: `Bearer ${tok}` };
  const m = await getJson(`https://registry-1.docker.io/v2/${repo}/manifests/${tag}`, { ...h, accept: 'application/vnd.oci.image.manifest.v1+json, application/vnd.docker.distribution.manifest.v2+json' }, signal);
  const layers = (m.layers as any[]).filter((l) => /gguf|model\.weight|mmproj/.test(l.mediaType) && l.size > 5_000_000);
  if (!layers.length) throw new Error(`${ref} bevat geen GGUF-model`);
  const base = `${repo.replace(/^ai\//, '')}-${tag}`.toLowerCase().replace(/[^a-z0-9.]+/g, '-');
  const main = layers.filter((l) => !/mmproj/.test(l.mediaType)).sort((a, b) => b.size - a.size)[0];
  if (layers.filter((l) => l.size > main.size * 0.8).length > 1) throw new Error(`${ref} bestaat uit meerdere delen en wordt nog niet ondersteund`);
  const proj = layers.find((l) => l !== main);
  const file = (l: any, name: string): RemoteFile => ({ url: `https://registry-1.docker.io/v2/${repo}/blobs/${l.digest}`, headers: h, size: l.size, sha256: l.digest.replace('sha256:', ''), name });
  return { source: `Docker Hub · ${ref}`, files: [file(main, `${base}.gguf`), ...(proj ? [file(proj, `${base}.mmproj.gguf`)] : [])] };
}

export async function resolveHf(repo: string, quant = 'Q4_K_M', signal?: AbortSignal): Promise<ResolvedModel> {
  const tree: any[] = await getJson(`https://huggingface.co/api/models/${repo}/tree/main?recursive=1`, {}, signal);
  const g = tree.filter((f) => f.type === 'file' && /\.gguf$/i.test(f.path) && !/-\d{5}-of-\d{5}/.test(f.path));
  const models = g.filter((f) => !/mmproj|imatrix|draft|mtp/i.test(f.path));
  const wanted = [quant, 'Q4_K_M', 'Q4_K_S', 'Q4_0', 'Q5_K_M', 'IQ4_XS', 'Q8_0'];
  const main = wanted.map((q) => models.find((f) => f.path.toUpperCase().includes(q))).find(Boolean) ?? models.sort((a, b) => a.size - b.size)[0];
  if (!main) throw new Error(`${repo} bevat geen bruikbaar GGUF-bestand`);
  const proj = g.filter((f) => /mmproj/i.test(f.path)).sort((a, b) => Number(/f16/i.test(b.path)) - Number(/f16/i.test(a.path)))[0];
  const stem = main.path.split('/').pop()!.replace(/\.gguf$/i, '');
  const file = (f: any, name: string): RemoteFile => ({ url: `https://huggingface.co/${repo}/resolve/main/${f.path.split('/').map(encodeURIComponent).join('/')}`, size: f.lfs?.size ?? f.size, sha256: f.lfs?.oid ?? null, name });
  return { source: `Hugging Face · ${repo}`, files: [file(main, `${stem}.gguf`), ...(proj ? [file(proj, `${stem}.mmproj.gguf`)] : [])] };
}

/** Free text search for more GGUF models. */
export async function searchHf(q: string): Promise<{ repo: string; downloads: number; likes: number; updated: string }[]> {
  const rows: any[] = await getJson(`https://huggingface.co/api/models?filter=gguf&search=${encodeURIComponent(q)}&sort=downloads&direction=-1&limit=20`);
  return rows.map((r) => ({ repo: r.id, downloads: r.downloads ?? 0, likes: r.likes ?? 0, updated: r.lastModified ?? '' }));
}

export async function resolveRef(ref: string, signal?: AbortSignal): Promise<ResolvedModel> {
  const c = CATALOG.find((m) => m.id === ref);
  if (c) {
    const errors: string[] = [];
    if (c.hub) { try { return await resolveHub(c.hub, signal); } catch (e) { errors.push((e as Error).message); } }
    if (c.hf) { try { return await resolveHf(c.hf, c.hfQuant, signal); } catch (e) { errors.push((e as Error).message); } }
    throw new Error(`${c.name} is nu niet te downloaden: ${errors.join('; ')}`);
  }
  if (ref.startsWith('hub:')) return resolveHub(ref.slice(4), signal);
  const [repo, quant] = ref.replace(/^hf:/, '').replace(/^https:\/\/huggingface\.co\//, '').split(':');
  if (!/^[\w.-]+\/[\w.-]+$/.test(repo)) throw new Error('Geef een model uit de lijst of een Hugging Face-naam zoals maker/model-GGUF.');
  return resolveHf(repo, quant, signal);
}

/** Downloads with resume and checksum. The final name only appears once the file is complete and verified. */
export async function downloadFile(f: RemoteFile, target: string, onProgress: (done: number, total: number) => void, signal?: AbortSignal): Promise<void> {
  if (existsSync(target) && f.size && statSync(target).size === f.size) { onProgress(f.size, f.size); return; }
  mkdirSync(dirname(target), { recursive: true });
  const part = target + '.part';
  let have = existsSync(part) ? statSync(part).size : 0;
  if (f.size && have > f.size) { rmSync(part); have = 0; }
  const free = statfsSync(dirname(target)); const freeBytes = free.bavail * free.bsize;
  if (f.size && f.size - have > freeBytes - (500 << 20)) throw new Error(`Te weinig schijfruimte: ${fmtBytes(f.size - have)} nodig, ${fmtBytes(freeBytes)} vrij.`);
  for (let attempt = 0; !f.size || have < f.size; attempt++) {
    const ac = new AbortController(); let idle = setTimeout(() => ac.abort(), 45_000);
    try {
      const res = await fetch(f.url, { headers: { ...f.headers, ...(have ? { range: `bytes=${have}-` } : {}) }, signal: signal ? AbortSignal.any([signal, ac.signal]) : ac.signal });
      if (!res.ok) throw new Error(`Download mislukt (${res.status})`);
      if (have && res.status !== 206) have = 0;
      const total = f.size || have + Number(res.headers.get('content-length') ?? 0);
      const out = createWriteStream(part, { flags: have ? 'a' : 'w' });
      let last = 0;
      try {
        for await (const chunk of res.body as any) {
          clearTimeout(idle); idle = setTimeout(() => ac.abort(), 45_000);
          if (!out.write(chunk)) await new Promise<void>((r) => { out.once('drain', () => r()); });
          have += chunk.length;
          if (Date.now() - last > 400) { last = Date.now(); onProgress(have, total); }
        }
      } finally { await new Promise<void>((r) => { out.end(() => r()); }); }
      onProgress(have, total);
      if (!f.size || have >= f.size) break;
    } catch (e) {
      if (signal?.aborted) throw new Error('Download gestopt. Je kunt later verdergaan waar je was.');
      if (attempt >= 5) throw e;
      have = existsSync(part) ? statSync(part).size : 0;
      await new Promise((r) => { setTimeout(r, 1500 * (attempt + 1)); });
    } finally { clearTimeout(idle); }
  }
  if (f.sha256) {
    const h = createHash('sha256');
    for await (const c of createReadStream(part)) h.update(c);
    if (h.digest('hex') !== f.sha256) { rmSync(part); throw new Error('Het gedownloade bestand is beschadigd (controlegetal klopt niet) en is verwijderd. Probeer het opnieuw.'); }
  }
  renameSync(part, target);
}
export const modelPath = (dir: string, name: string): string => join(dir, name.replace(/[^\w.-]+/g, '-'));
