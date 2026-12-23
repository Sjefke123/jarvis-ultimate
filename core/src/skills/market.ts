import { existsSync, readFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import type { SettingsStore } from '../config.ts';
import { HttpError } from '../lib/http.ts';
import { errMsg, parseJson, sha256 } from '../lib/util.ts';
import { cosine, hashVec } from '../memory/vector.ts';
import { guardedFetch } from '../security/netguard.ts';
import type { Skills } from './store.ts';
import type { Bundle } from './types.ts';

/** Skills from the local catalogue and from optional external lists. Nothing is trusted: hash, scan and tests come before installing. */
export class Market {
  private skills: Skills; private settings: SettingsStore; private dir: string; private cache = new Map<string, { at: number; items: any[] }>(); errors: Record<string, string> = {};
  constructor(skills: Skills, settings: SettingsStore, dir: string) { this.skills = skills; this.settings = settings; this.dir = dir; }
  private async source(src: string, fresh: boolean): Promise<any[]> {
    if (src === 'lokaal') { const p = join(this.dir, 'index.json'); return existsSync(p) ? parseJson<any>(readFileSync(p, 'utf8'), { skills: [] }).skills : []; }
    const c = this.cache.get(src); if (c && !fresh && Date.now() - c.at < 3600_000) return c.items; if (!/^https:\/\//.test(src)) throw new HttpError(400, 'Een marktplaatsbron moet met https:// beginnen.');
    const r = await guardedFetch(src, {}, { maxBytes: 3 << 20, timeoutMs: 12_000 }); if (r.status !== 200) throw new Error(`fout ${r.status}`); const j = JSON.parse(r.body.toString('utf8')); if (!Array.isArray(j.skills)) throw new Error('geen geldige lijst'); this.cache.set(src, { at: Date.now(), items: j.skills }); return j.skills;
  }
  async list(fresh = false): Promise<any[]> {
    const out = new Map<string, any>(); this.errors = {};
    await Promise.all(['lokaal', ...this.settings.all.marketplace.sources].map(async (src) => { try { for (const s of await this.source(src, fresh)) if (typeof s?.id === 'string' && typeof s.sha256 === 'string') { const key = `${s.id}@${s.version}`; if (!out.has(key) || src === 'lokaal') out.set(key, { ...s, source: src }); } } catch (e) { this.errors[src] = errMsg(e); } }));
    const have = new Map(this.skills.list().map((s) => [s.id, s.version])); return [...out.values()].map((s) => ({ ...s, installed: have.get(s.id) ?? null })).sort((a, b) => String(a.name).localeCompare(String(b.name)));
  }
  async search(q: string): Promise<any[]> { const v = hashVec(q); return (await this.list()).map((s) => ({ ...s, score: cosine(v, hashVec(`${s.name} ${s.description} ${s.category}`)) })).filter((s) => s.score > 0.15).sort((a, b) => b.score - a.score); }
  async fetch(sid: string, source?: string): Promise<{ bundle: Bundle; item: any }> {
    const item = (await this.list()).find((s) => s.id === sid && (!source || s.source === source)); if (!item) throw new HttpError(404, 'Deze skill staat niet in de marktplaats.'); if (!/^[\w./-]+$/.test(item.file) || item.file.includes('..')) throw new HttpError(400, 'Ongeldige bestandsnaam in de marktplaats.');
    const raw = item.source === 'lokaal' ? readFileSync(join(this.dir, item.file), 'utf8') : (await guardedFetch(new URL(item.file, `${dirname(item.source)}/`).href, {}, { maxBytes: 2 << 20, timeoutMs: 20_000 })).body.toString('utf8');
    const bundle = this.skills.parseImport(JSON.parse(raw)); if (sha256(JSON.stringify(bundle)) !== item.sha256) throw new HttpError(400, 'Het controlegetal van deze skill klopt niet. Niet geïnstalleerd.', 'skill_hash'); if (bundle.manifest.id !== item.id) throw new HttpError(400, 'Deze skill geeft zich uit voor een andere.'); return { bundle, item };
  }
  /** Everything for the approval screen: scan result, permissions, conflicts and a test run in isolation. */
  async preview(sid: string, source?: string): Promise<any> { const { bundle, item } = await this.fetch(sid, source), check = this.skills.inspect(bundle); return { item, check, manifest: bundle.manifest, docs: bundle.docs, code: bundle.code, test: check.problems.length || check.scan.verdict === 'gevaarlijk' ? null : await this.skills.test(bundle) }; }
  async install(sid: string, source: string | undefined, hash: string): Promise<any> { const { bundle, item } = await this.fetch(sid, source); if (this.skills.inspect(bundle).hash !== hash) throw new HttpError(409, 'De skill is veranderd sinds je hem bekeek. Bekijk hem opnieuw.'); const test = await this.skills.test(bundle); if (!test.ok) throw new HttpError(422, `De tests van deze skill mislukken: ${test.results.filter((r) => !r.ok).map((r) => r.name).join(', ')}.`); return this.skills.install(bundle, { source: item.source === 'lokaal' ? 'marktplaats' : item.source, by: 'user', test, grant: true, note: 'Uit de marktplaats' }); }
}
