import { WebSocketServer, type WebSocket } from 'ws';
import { existsSync, readFileSync, writeFileSync } from 'node:fs';
import { timingSafeEqual } from 'node:crypto';
import { join } from 'node:path';
import os from 'node:os';
import qrcode from 'qrcode-generator';
import { resourceDir, type Core } from '../core.ts';
import { VERSION } from '../config.ts';
import { HttpError, HttpServer, isLoopback, isTailnet, type Ctx } from '../lib/http.ts';
import { fingerprint, selfSigned } from '../lib/cert.ts';
import { errMsg, id } from '../lib/util.ts';
import { PERMISSIONS } from '../security/permissions.ts';
import { Areas } from '../security/areas.ts';
import { PRESETS } from '../ai/providers.ts';
import { AGENTS } from '../agents/defs.ts';
import { EVENTS, RECIPES } from '../automation/engine.ts';
import { cpuPercent, disks, gpuLoad } from '../tools/computer.ts';
import { battery, freeRamMb } from '../ai/hardware.ts';
import { TYPES } from '../integrations/plugins.ts';
import { unwav } from '../voice/voice.ts';
import { VoiceSession } from '../voice/session.ts';
import { appRoot } from '../maintenance/maintenance.ts';
import { automationIn, automationOut, memoryOut, tagsIn, taskOut, triggerOut } from './shapes.ts';

/** Events a client may see; anything else stays inside. */
const PUBLIC = new Set(['settings.changed', 'approval.request', 'approval.done', 'notification', 'server.status', 'server.alert', 'server.recovered', 'servers.changed', 'task.update', 'skills.changed', 'models.changed', 'chat.changed', 'chat.message', 'automation.changed', 'automation.done', 'plugins.changed', 'device.online', 'device.offline', 'device.info', 'voice.stop', 'voice.changed', 'agent.start', 'agent.end', 'project.changed', 'levels.changed', 'maintenance.health', 'maintenance.backup', 'learning.suggestion', 'policy.changed']);
const ok = { ok: true };

export function addresses(): string[] { return Object.values(os.networkInterfaces()).flat().filter((a) => a && !a.internal && a.family === 'IPv4').map((a) => a!.address).sort((a, b) => Number(isTailnet(b)) - Number(isTailnet(a))); }
/** Addresses a phone can really use: bridges of Docker and virtual machines never lead anywhere from outside. */
export function reachable(nets: NodeJS.Dict<os.NetworkInterfaceInfo[]> = os.networkInterfaces()): string[] { return Object.entries(nets).filter(([n]) => !/^(docker|br-|veth|virbr|vmnet|vboxnet|lxc|lxd|podman|cni|flannel)|vEthernet|VirtualBox|VMware|Hyper-V|WSL/i.test(n)).flatMap(([, l]) => l ?? []).filter((a) => !a.internal && a.family === 'IPv4' && !a.address.startsWith('169.254.')).map((a) => a.address).sort((a, b) => Number(isTailnet(a)) - Number(isTailnet(b))).slice(0, 5); }
export function certificate(k: Core): { key: string; cert: string; fp: string } {
  const c = join(k.dataDir, 'tls-cert.pem'); if (!k.vault.has('tls:key') || !existsSync(c)) { const s: any = selfSigned('JARVIS', ['localhost', '127.0.0.1', os.hostname(), ...addresses()]); k.vault.set('tls:key', s.key, 'Privésleutel van het eigen certificaat'); writeFileSync(c, s.cert); }
  const cert = readFileSync(c, 'utf8'); return { key: k.vault.get('tls:key')!, cert, fp: fingerprint(cert) };
}

export async function serve(k: Core, o: { port?: number; host?: string; staticDir?: string | null } = {}): Promise<{ http: HttpServer; port: number; fp: string; close(): Promise<void> }> {
  const tls = certificate(k), net = k.settings.all.network, dash = [join(resourceDir(), 'dashboard'), join(resourceDir(), 'dist', 'dashboard')].find((d) => existsSync(join(d, 'app.js'))) ?? null;
  const http = new HttpServer({ verify: (t, ip, loop) => k.auth.verify(t, ip, loop), onError: (p, e) => k.log.error(`Fout bij ${p}`, e), staticDir: o.staticDir === undefined ? dash : o.staticDir, allowPlainLan: () => k.settings.all.network.allowPlainLan, allowedHosts: () => [...k.settings.all.network.allowedHosts, os.hostname(), ...addresses()] }, tls);
  const r = http.route.bind(http), J = (c: Ctx) => c.json<any>(), uact = { type: 'user' as const, id: 'user' }, chats = new Map<string, AbortController>(), hooks = new Map<string, number[]>();
  const tctx = (signal: AbortSignal) => ({ actor: uact, runId: id('run'), signal, agent: 'main', depth: 0, emit: () => undefined }), life = new AbortController();

  // ---- sign in ----
  r('GET /api/hello', () => ({ app: 'jarvis', name: k.settings.all.general.name, version: VERSION, hasOwner: k.auth.hasOwner(), os: k.osName, host: os.hostname(), fingerprint: tls.fp }), { public: true });
  const meta = (c: Ctx, b: any) => ({ ip: c.ip, device: String(b.device || 'Browser').slice(0, 60), platform: String(b.platform || 'web').slice(0, 20), loopback: c.loopback });
  r('POST /api/setup', async (c) => { const b = await J(c), s = k.auth.setup({ password: b.password, name: b.name, code: b.code } as any, meta(c, b) as any); if (b.name) k.settings.patch({ general: { userName: String(b.name).slice(0, 60) } }); return { token: s.token, name: k.auth.ownerName() }; }, { public: true });
  r('POST /api/login', async (c) => { const b = await J(c), s = k.auth.login(b.password, meta(c, b) as any); return { token: s.token, name: k.auth.ownerName() }; }, { public: true });
  r('POST /api/local-login', (c) => { const t = String(c.req.headers['x-jarvis-local'] ?? ''), w = process.env.JARVIS_LOCAL_TOKEN ?? ''; if (!w || !c.loopback || t.length !== w.length || !timingSafeEqual(Buffer.from(t), Buffer.from(w))) throw new HttpError(403, 'Niet toegestaan.'); if (!k.auth.hasOwner()) throw new HttpError(409, 'Stel eerst een wachtwoord in.', 'no_owner'); return { token: w, name: k.auth.ownerName() }; }, { public: true });
  r('POST /api/pair/finish', async (c) => { const b = await J(c), s = k.auth.finishPairing(b.code, { ip: c.ip, device: String(b.device ?? ''), platform: String(b.platform ?? '') }); k.notify('Nieuw apparaat gekoppeld', String(b.device ?? 'Apparaat'), 'info'); return { token: s.token, name: k.auth.ownerName(), deviceId: `dev_${s.session.id.replace(/^ses_/, '')}` }; }, { public: true });
  r('POST /hook/:token', async (c) => { const [aid, tok] = c.params.token.split('.'), h = (hooks.get(c.ip) ?? []).filter((t) => Date.now() - t < 60_000); if (h.length > 60) throw new HttpError(429, 'Te veel aanroepen.'); h.push(Date.now()); hooks.set(c.ip, h); let b: any = {}; try { b = await J(c); } catch { /* empty body */ } return k.automation.webhook(aid, tok ?? '', b); }, { public: true });

  // ---- general ----
  r('POST /api/logout', (c) => { if (c.session && !c.session.local) { k.auth.revoke(c.session.id); k.devices.dropSession(c.session.id); } return ok; });
  r('GET /api/sessions', (c) => k.auth.sessions().map((s) => ({ id: s.id, device: s.device_name, platform: s.platform, ip: s.ip, created_at: s.created_at, last_seen: s.last_seen, current: s.id === c.session?.id })));
  r('DELETE /api/sessions/:id', (c) => { k.auth.revoke(c.params.id); k.devices.dropSession(c.params.id); dropSockets(c.params.id); return ok; });
  r('POST /api/password', async (c) => { const b = await J(c); k.auth.changePassword(b.old, b.next, c.session!.id); dropSockets(null, c.session!.id); return ok; });
  r('POST /api/pair/start', (c) => {
    const p = k.auth.startPairing(c.session!.device_name), lan = !['127.0.0.1', 'localhost', '::1'].includes(o.host ?? net.host), urls = (lan ? reachable() : []).map((a) => `https://${a}:${http.port}`), q = new URLSearchParams([...(urls.length ? urls : [`https://127.0.0.1:${http.port}`]).map((u) => ['url', u]), ['code', p.code], ['fp', tls.fp]]), link = `jarvis://pair?${q}`, qr = qrcode(0, 'M'); qr.addData(link); qr.make();
    return { ...p, urls, fingerprint: tls.fp, link, qr: qr.createSvgTag({ cellSize: 4, margin: 8, scalable: true }), reachable: lan, ...(lan ? {} : { hint: 'JARVIS is nu alleen op deze computer bereikbaar. Zet bij Instellingen → Netwerk “Bereikbaar voor je telefoon” aan en start opnieuw.' }) };
  });
  let sys: { at: number; v: Promise<any> } | null = null;
  const system = (): Promise<any> => { if (!sys || Date.now() - sys.at > 2500) sys = { at: Date.now(), v: (async () => { const [hw, cpu, d, b, g] = await Promise.all([k.hardware(), cpuPercent(), disks(), battery(), gpuLoad().catch(() => null)]), free = freeRamMb(), main: any = [...d].sort((a: any, c: any) => (c.total ?? 0) - (a.total ?? 0))[0]; return { cpu, ram: Math.round(100 * (1 - free / hw.ramMb)), ramTotalMb: hw.ramMb, ramUsedMb: hw.ramMb - free, disk: main?.percent ?? null, diskFreeMb: hw.diskFreeMb, ...(b.present ? { battery: b } : {}), ...(g ? { gpu: g } : {}) }; })() }; return sys.v; };
  r('GET /api/status', async () => { const [st, s] = await Promise.all([k.ai.status(), system()]), last = k.db.get('SELECT provider,model,local FROM ai_calls WHERE ok=1 ORDER BY id DESC LIMIT 1'), sv = k.servers.list(); return { version: VERSION, uptime: Math.round((Date.now() - k.startedAt) / 1000), host: os.hostname(), os: k.osName, ai: { online: st.providers.some((p: any) => p.usable && !p.local), local: st.localModels > 0 || st.providers.some((p: any) => p.usable && p.local), mode: st.mode, ready: st.ready, current: last ? { provider: last.provider, providerName: last.provider === 'local' ? 'Deze computer' : k.ai.provider(last.provider)?.name ?? last.provider, model: last.model, local: !!last.local } : null, running: st.running, ...(st.ready ? {} : { problem: 'Er is nog geen AI-model beschikbaar.' }) }, system: s, tasks: k.tasks.running, approvals: k.perms.pending().length, unread: Number(k.db.get('SELECT count(*) n FROM notifications WHERE read=0')?.n ?? 0), level: k.levels.view().level, servers: { total: sv.length, offline: sv.filter((x) => x.enabled && !x.online).length }, voice: { ...k.settings.all.voice, wakeReady: k.voice.wakeReady, sttReady: k.voice.sttReady }, agents: [...k.runner.active.values()].map(({ stop: _s, ...a }: any) => a), jarvisRamMb: Math.round(process.memoryUsage().rss / 1048576) }; });
  r('GET /api/settings', () => k.settings.all);
  r('PATCH /api/settings', async (c) => { const b = await J(c); const s = k.settings.patch(b); k.audit.add('user', 'settings.change', Object.entries(b).flatMap(([g, x]) => Object.keys(x as any).map((y) => `${g}.${y}`)).join(', ')); return s; });
  r('GET /api/notifications', (c) => k.db.all('SELECT * FROM notifications ORDER BY ts DESC LIMIT ?', Math.min(200, Number(c.query.limit) || 60)).map((n) => ({ ...n, read: !!n.read, data: JSON.parse(n.data || '{}') })));
  r('POST /api/notifications/read', async (c) => { const b = await J(c).catch(() => ({})); if (b.id) k.db.run('UPDATE notifications SET read=1 WHERE id=?', b.id); else k.db.run('UPDATE notifications SET read=1'); return ok; });
  r('GET /api/search', async (c) => { const q = String(c.query.q ?? '').trim(); if (q.length < 2) return []; const like = `%${q.replace(/[%_\\]/g, '\\$&')}%`, low = q.toLowerCase(); return [...k.chat.list({ q, limit: 8 }).map((x) => ({ type: 'chat', id: x.id, title: x.title, text: x.preview ?? '', at: x.updated_at })), ...(await k.memory.search(q, { limit: 8 } as any)).map((m) => ({ type: 'memory', id: m.id, title: m.text.slice(0, 80), text: m.text, at: m.updated_at })), ...k.skills.list().filter((s) => `${s.name} ${s.description}`.toLowerCase().includes(low)).slice(0, 6).map((s) => ({ type: 'skill', id: s.id, title: s.name, text: s.description, at: null })), ...k.db.all("SELECT * FROM tasks WHERE title LIKE ? ESCAPE '\\' ORDER BY ts DESC LIMIT 6", like).map((t) => ({ type: 'task', id: t.id, title: t.title, text: t.status, at: t.ts })), ...k.automation.list().filter((a) => a.name.toLowerCase().includes(low)).map((a) => ({ type: 'automation', id: a.id, title: a.name, text: a.describe, at: a.last_run })), ...k.projects.list().filter((p) => p.name.toLowerCase().includes(low)).map((p) => ({ type: 'project', id: p.id, title: p.name, text: p.status, at: p.updated_at }))]; });
  r('GET /api/logs', (c) => { const L = ['debug', 'info', 'warn', 'error'], min = Math.max(0, L.indexOf(c.query.level || 'info')), q = (c.query.q ?? '').toLowerCase(); return k.logger.ring.filter((l) => L.indexOf(l.level) >= min && (!q || `${l.scope} ${l.msg}`.toLowerCase().includes(q))).slice(-Math.min(1000, Number(c.query.limit) || 300)).reverse(); });
  r('GET /api/audit', (c) => ({ rows: k.audit.list(Math.min(500, Number(c.query.limit) || 200), Number(c.query.before) || undefined, c.query.q ?? ''), verify: k.audit.verify() }));
  r('GET /api/stats', (c) => {
    const n = Math.min(365, Math.max(1, Number(c.query.days) || 30)), since = Date.now() - n * 86400_000, cnt = (sql: string, ...a: any[]): number => Number(k.db.get(sql, ...a)?.n ?? 0);
    return { days: k.db.all("SELECT strftime('%Y-%m-%d', ts/1000, 'unixepoch', 'localtime') day, count(*) calls, coalesce(sum(prompt_tokens),0) tokens_in, coalesce(sum(completion_tokens),0) tokens_out, sum(local) local, sum(ok=0) errors, sum(cached) cached, round(avg(CASE WHEN ok=1 AND cached=0 THEN ms END)) avg_ms FROM ai_calls WHERE ts>? GROUP BY day ORDER BY day", since), models: k.db.all('SELECT provider,model,count(*) calls,sum(ok) ok,round(avg(CASE WHEN ok=1 THEN ms END)) avg_ms,round(avg(CASE WHEN ok=1 AND ms>ttft AND completion_tokens>8 THEN completion_tokens*1000.0/(ms-ttft) END),1) tps,max(local) local FROM ai_calls WHERE ts>? AND cached=0 GROUP BY provider,model ORDER BY calls DESC LIMIT 25', since).map((m) => ({ ...m, local: !!m.local, providerName: m.provider === 'local' ? 'Deze computer' : k.ai.provider(m.provider)?.name ?? m.provider })), tools: k.db.all("SELECT substr(action,6) name, count(*) n, sum(result='mislukt') errors FROM audit WHERE action LIKE 'tool.%' AND ts>? GROUP BY action ORDER BY n DESC LIMIT 20", since), chats: cnt('SELECT count(*) n FROM conversations'), memories: cnt('SELECT count(*) n FROM memories WHERE deleted=0'), skills: k.skills.list().length, tasks: cnt('SELECT count(*) n FROM tasks WHERE ts>?', since), skillRuns: cnt('SELECT coalesce(sum(calls),0) n FROM skills') };
  });

  // ---- chat ----
  r('POST /api/chat', async (c) => {
    const b = await c.json<any>(), s = c.sse(), ac = new AbortController(); let cid = b.convId as string | undefined; s.signal.addEventListener('abort', () => ac.abort()); if (cid) chats.set(cid, ac);
    try { await k.chat.send({ convId: cid, text: String(b.text ?? ''), images: b.images, agent: b.agent, model: b.model, provider: b.provider, prefer: b.prefer, projectId: b.projectId, voice: !!b.voice, origin: c.session?.platform, signal: ac.signal, emit: (e, d) => { if (e === 'run.start') { cid = d.convId; chats.set(d.convId, ac); } s.send(e, d); } }); }
    catch (e) { s.send('error', { message: errMsg(e) }); } finally { if (cid && chats.get(cid) === ac) chats.delete(cid); s.close(); }
  }, { cost: 3 });
  r('POST /api/chat/stop', async (c) => { chats.get((await J(c)).convId)?.abort(); return ok; });
  r('GET /api/chats', (c) => k.chat.list({ q: c.query.q, archived: c.query.archived === '1', projectId: c.query.projectId }));
  r('GET /api/chats/:id', (c) => ({ ...k.chat.row(c.params.id), messages: k.chat.messages(c.params.id) }));
  r('PATCH /api/chats/:id', async (c) => { k.chat.update(c.params.id, await J(c)); return ok; });
  r('DELETE /api/chats/:id', (c) => { k.chat.remove(c.params.id); return ok; });
  r('POST /api/feedback', async (c) => { const b = await J(c); k.learning.feedback(b.messageId, b.rating, b.note ?? ''); return ok; });

  // ---- approvals and security ----
  const appr = (a: any) => ({ ...a, created_at: a.ts });
  r('GET /api/approvals', () => ({ pending: k.perms.pending().map(appr), history: k.perms.history(100).map(appr) }));
  r('POST /api/approvals/:id', async (c) => { const b = await J(c); k.perms.decide(c.params.id, b.approve === true, ['once', 'run', 'always'].includes(b.scope) ? b.scope : 'once', c.session!.device_name); return ok; });
  r('GET /api/permissions', () => ({ defs: PERMISSIONS.map((p) => ({ id: p.id, nl: p.nl, en: p.en, risk: p.risk, def: p.def, max: p.max })), policies: k.perms.policies().map((p) => ({ actor: p.scope, permission: p.permission, effect: p.effect })) }));
  r('PUT /api/permissions', async (c) => { const b = await J(c), a = String(b.actor || '*'); if (!/^(\*|(agent|skill|automation):[\w-]+)$/.test(a)) throw new HttpError(400, 'Onbekende uitvoerder.'); k.perms.setPolicy(a, b.permission, b.effect); return ok; });
  const areas = new Areas(k.perms);
  r('GET /api/control', () => ({ areas: areas.list() }));
  r('PUT /api/control', async (c) => { const b = await J(c); areas.set(String(b.area || ''), b.level); return { areas: areas.list() }; });
  r('GET /api/security', () => k.securityReport());
  r('GET /api/secrets', () => k.vault.list().filter((s) => s.name !== 'tls:key'));
  r('DELETE /api/secrets/:name', (c) => { if (c.params.name === 'tls:key') throw new HttpError(400, 'Deze sleutel is nodig voor de beveiligde verbinding.'); k.vault.delete(c.params.name); k.audit.add('user', 'secret.delete', c.params.name); k.ai.reload(); return ok; });

  // ---- AI ----
  r('GET /api/ai/presets', () => PRESETS.map((p, i) => ({ id: `${p.type}-${i}`, type: p.type, name: p.name, url: p.baseUrl, free: p.free, needsKey: p.needsKey, keyUrl: p.keyUrl, note: p.nl, noteEn: p.en, local: /127\.0\.0\.1/.test(p.baseUrl) && p.type !== 'freellmapi' })));
  const provs = async () => (await k.ai.status()).providers.map((p: any) => ({ ...p, url: p.baseUrl, status: !p.enabled ? 'uit' : p.cooldown ? 'pauze' : p.error ? 'fout' : p.usable ? 'werkt' : 'leeg' }));
  r('GET /api/ai/providers', provs);
  r('POST /api/ai/providers', async (c) => { const b = await J(c), pid = k.ai.save({ id: b.id || undefined, type: b.type, name: b.name, baseUrl: b.url ?? b.baseUrl, key: b.key, enabled: b.enabled, priority: b.priority, options: b.options }); await k.ai.modelsOf(pid, true); k.audit.add('user', 'provider.save', String(b.name ?? pid)); return (await provs()).find((p: any) => p.id === pid); });
  r('DELETE /api/ai/providers/:id', (c) => { k.ai.remove(c.params.id); k.audit.add('user', 'provider.remove', c.params.id); return ok; });
  r('POST /api/ai/providers/:id/test', async (c) => { const t = Date.now(), p = k.ai.provider(c.params.id); if (!p) throw new HttpError(409, 'Zet deze aanbieder eerst aan.'); k.ai.clearCooldown(c.params.id); try { await k.ai.modelsOf(c.params.id, true); const st = (await provs()).find((x: any) => x.id === c.params.id); if (st.error) throw new Error(st.error); const x = await k.ai.chat({ messages: [{ role: 'user', content: 'Antwoord met alleen: ok' }], maxTokens: 400, noThink: true } as any, { provider: c.params.id, kind: 'simple' }); if (x.provider !== c.params.id) throw new Error(x.tried?.[0]?.error ?? 'Deze aanbieder gaf geen antwoord.'); return { ok: true, text: `${x.model} antwoordde: ${x.text.trim().slice(0, 80)}`, ms: Date.now() - t, models: st.models }; } catch (e) { return { ok: false, text: errMsg(e), ms: Date.now() - t, models: 0 }; } });
  r('POST /api/ai/detect', async () => (await k.ai.discover()).map((d) => ({ ...d, url: d.baseUrl })));
  const bench = () => new Map(k.db.all('SELECT * FROM benchmarks').map((b) => [`${b.provider}|${b.model}`, b]));
  r('GET /api/ai/models', async (c) => { const b = bench(); return (await k.ai.allModels(c.query.fresh === '1')).map((m) => { const x = b.get(`${m.provider}|${m.id}`); return { provider: m.provider, providerName: m.provider === 'local' ? 'Deze computer' : k.ai.provider(m.provider)?.name ?? m.provider, id: m.id, name: m.label ?? m.id, local: m.local, ready: m.ready !== false, caps: { ...m.caps, embedding: m.caps.embed }, quality: m.quality, speed: x ? Math.round(x.tps * 10) / 10 : null, ttft: x?.ttft ?? null, ctx: m.ctx, params: m.params, free: m.free }; }).sort((a, z) => (z.speed ?? 0) - (a.speed ?? 0) || z.quality - a.quality); });
  r('GET /api/ai/bots', async () => { const plan = await k.ai.botPlan(AGENTS), cfg = k.settings.all.ai.bots; return AGENTS.map((a) => { const p: any = plan[a.id]; return { id: a.id, name: a.name, nl: a.name, en: a.name, desc: a.nl, descEn: a.en, icon: a.icon, config: cfg[a.id] ?? { prefer: 'auto', provider: '', model: '' }, pick: p ? { provider: p.provider, providerName: p.provider === 'local' ? 'Deze computer' : p.providerName, model: p.model, name: p.label ?? p.model, local: p.local, reason: (p.why ?? []).join(', ') } : null }; }); });
  r('PUT /api/ai/bots/:id', async (c) => { if (!AGENTS.some((a) => a.id === c.params.id)) throw new HttpError(404, 'Deze bot bestaat niet.'); const b = await J(c); if (!['auto', 'snel', 'slim', 'lokaal', 'online'].includes(b.prefer)) throw new HttpError(400, 'Onbekende voorkeur.'); k.settings.patch({ ai: { bots: { ...k.settings.all.ai.bots, [c.params.id]: { prefer: b.prefer, provider: String(b.provider ?? ''), model: String(b.model ?? '') } } } }); return ok; });
  r('GET /api/ai/hardware', (c) => k.hardware(c.query.fresh === '1'));
  r('GET /api/ai/local', async () => { const hw = await k.hardware(), e = await k.local.engineStatus(), b = bench(), cat = k.local.catalog(hw), best = cat.filter((x) => x.fit.ok && x.tags.includes('chat')), pick = best.filter((x) => (x.estTps ?? 0) >= 12).sort((a, z) => z.quality - a.quality)[0] ?? best[0]; return { engine: e, models: k.local.list().map((m) => ({ id: m.id, name: cat.find((x) => x.id === m.catalogId)?.name ?? (m.info.name || m.id), size: m.info.sizeBytes, running: m.running, vision: !!m.mmproj, catalogId: m.catalogId ?? null, tps: b.get(`local|${m.id}`)?.tps ?? null })).sort((x, y) => (y.tps ?? 0) - (x.tps ?? 0)), running: k.local.status(), downloads: k.local.downloading(), catalog: cat.map((x) => ({ id: x.id, name: x.name, size: x.mb * 1048576, ramMb: x.fit.needMb, params: x.params, good: x.tags, quality: x.quality, note: x.nl, noteEn: x.en, fits: x.fit.ok, where: x.fit.where, fitNote: x.fit.note, estTps: x.estTps, recommended: x.id === pick?.id, installed: x.installed })) }; });
  r('POST /api/ai/local/engine', () => ({ task: k.tasks.start({ title: 'Lokale AI-motor installeren', kind: 'download' }, async (h) => { h.step('llama.cpp downloaden'); let last = 0; const p = await k.local.installEngine((d, t) => { if (Date.now() - last > 500) { last = Date.now(); h.progress(t ? d / t : 0); } }); k.bus.emit('models.changed', { provider: 'local' }); return { tekst: 'De lokale AI-motor is klaar.', pad: p }; }).id }));
  r('POST /api/ai/local/pull', async (c) => { const { ref } = await J(c); if (typeof ref !== 'string' || !ref) throw new HttpError(400, 'Kies een model.'); return { task: k.tasks.start({ title: `Model downloaden: ${ref}`, kind: 'download', ref }, async (h) => { h.signal.addEventListener('abort', () => k.local.cancelDownload(ref)); if (!k.local.binary()) { h.step('Eerst de lokale AI-motor installeren'); await k.local.installEngine(); } h.step('Model downloaden'); const t = setInterval(() => { const d = k.local.downloading().find((x) => x.ref === ref); if (d?.total) h.progress((d.done / d.total) * 0.95); }, 1000); let mid: string; try { mid = await k.local.download(ref); } finally { clearInterval(t); } h.step('Snelheid meten'); let tps: number | null = null; try { tps = (await k.ai.benchmark('local', mid)).tps; } catch (e) { k.log.warn('Meting mislukt', errMsg(e)); } k.bus.emit('models.changed', { provider: 'local' }); return { tekst: `${mid} is klaar${tps ? ` (${Math.round(tps)} tokens per seconde)` : ''}.`, id: mid, tps }; }).id }; });
  r('POST /api/ai/local/cancel', async (c) => { k.local.cancelDownload((await J(c)).ref); return ok; });
  r('POST /api/ai/local/stop', async (c) => { await k.local.stop((await J(c)).id); return ok; });
  r('POST /api/ai/local/benchmark', async (c) => { const b = await J(c), t = Date.now(), x = await k.ai.benchmark(b.provider || 'local', b.id); return { tps: Math.round(x.tps * 10) / 10, ttft: Math.round(x.ttft), ms: Date.now() - t }; });
  r('DELETE /api/ai/local/:id', async (c) => { await k.local.remove(c.params.id); k.bus.emit('models.changed', { provider: 'local' }); return ok; });

  // ---- memory and learning ----
  r('GET /api/memories', async (c) => { const st = c.query.status as any; if (c.query.q) return (await k.memory.search(c.query.q, { limit: 60 } as any)).map(memoryOut).filter((m) => !c.query.kind || m.kind === c.query.kind); return k.memory.list({ kind: c.query.kind || undefined, projectId: c.query.projectId || undefined, state: st || undefined, limit: Math.min(1000, Number(c.query.limit) || 300) }).map(memoryOut).sort((a, b) => Number(b.pinned) - Number(a.pinned)); });
  r('POST /api/memories', async (c) => { const b = await J(c), x = k.memory.add({ text: String(b.text ?? ''), kind: b.kind, tags: tagsIn(b.tags, b.pinned), projectId: b.projectId ?? null, importance: b.importance ?? (b.pinned ? 0.95 : undefined), source: 'gebruiker' }); return { ...memoryOut(k.memory.get(x.id)), action: x.action }; });
  r('PATCH /api/memories/:id', async (c) => { const b = await J(c), cur = k.memory.get(c.params.id); if (cur.deleted) k.memory.restore(cur.id); const old = cur.tags ? cur.tags.split(',') : []; return memoryOut(k.memory.update(c.params.id, { text: b.text, kind: b.kind, importance: b.importance ?? (b.pinned === true ? 0.95 : undefined), validUntil: b.validUntil, ...(b.tags !== undefined || b.pinned !== undefined ? { tags: tagsIn(b.tags, b.pinned, old) } : {}) })); });
  r('DELETE /api/memories/:id', (c) => { k.memory.remove(c.params.id); return ok; });
  r('GET /api/memories/:id/history', (c) => k.memory.historyOf(c.params.id));
  r('GET /api/learning', () => ({ suggestions: k.learning.suggestions(), errors: k.learning.errors(), workflows: k.learning.workflows().map((w) => ({ ...w, enabled: !!w.enabled })), commands: k.db.all('SELECT rowid id, sample, count, last_ts FROM commands WHERE count>=2 ORDER BY count DESC LIMIT 50'), evaluations: k.learning.evaluations(), stats: k.learning.overview() }));
  r('POST /api/learning/suggestions/:id', async (c) => { const b = await J(c), s = k.learning.suggestion(c.params.id); k.learning.resolveSuggestion(s.id, b.accept ? 'accepted' : 'dismissed'); if (!b.accept) return ok; const d = s.detail; if (s.kind === 'skill' && d.skill) return k.factory.start({ request: `Herstel deze skill. Probleem: ${d.why ?? s.title}`, improve: d.skill }); if (s.kind === 'error' && d.signature) return { text: await k.learning.explainError(d.signature) }; if (s.kind === 'skill' || s.kind === 'command' || s.kind === 'automation') return k.factory.start({ request: String(d.request ?? d.sample ?? s.title) }); return ok; });
  r('POST /api/learning/workflows/:id/enabled', async (c) => { k.learning.setWorkflow(c.params.id, !!(await J(c)).on); return ok; });
  r('DELETE /api/learning/:soort/:id', (c) => { const i = c.params.id; if (c.params.soort === 'workflows') k.learning.removeWorkflow(i); else if (c.params.soort === 'errors') k.db.run('DELETE FROM error_patterns WHERE signature=?', i); else if (c.params.soort === 'commands') k.db.run('DELETE FROM commands WHERE rowid=?', Number(i)); else throw new HttpError(404, 'Onbekend onderdeel.'); return ok; });

  // ---- skills ----
  r('GET /api/skills', () => k.skills.list());
  r('POST /api/skills/inspect', async (c) => { const b = k.skills.parseImport((await J(c)).bundle), check = k.skills.inspect(b); return { check, manifest: b.manifest, code: b.code, docs: b.docs, test: check.problems.length || check.scan.verdict === 'gevaarlijk' ? null : await k.skills.test(b) }; });
  r('POST /api/skills/install', async (c) => { const x = await J(c), b = k.skills.parseImport(x.bundle), check = k.skills.inspect(b); if (check.hash !== x.hash) throw new HttpError(409, 'Bekijk de skill eerst en keur hem dan goed.'); const test = await k.skills.test(b); if (!test.ok) throw new HttpError(422, `De tests mislukken: ${test.results.filter((t) => !t.ok).map((t) => t.name).join(', ')}.`); return k.skills.install(b, { source: 'import', by: 'user', test, grant: true, note: 'Geïmporteerd' }); });
  r('GET /api/skills/:id', (c) => k.skills.detail(c.params.id));
  r('DELETE /api/skills/:id', (c) => { k.skills.remove(c.params.id); return ok; });
  r('POST /api/skills/:id/enabled', async (c) => { k.skills.setEnabled(c.params.id, !!(await J(c)).on); return ok; });
  r('POST /api/skills/:id/test', (c) => k.skills.testInstalled(c.params.id));
  r('POST /api/skills/:id/run', async (c) => { const b = await J(c); const x: any = await k.skills.run(c.params.id, b.action, b.args ?? {}, tctx(AbortSignal.any([life.signal, AbortSignal.timeout(120_000)]))); return { ok: !x.error, value: x.value, error: x.error, logs: x.logs, ms: x.ms }; });
  r('POST /api/skills/:id/rollback', async (c) => k.skills.rollback(c.params.id, (await J(c)).version));
  r('POST /api/skills/:id/config', async (c) => { k.skills.configure(c.params.id, await J(c)); return ok; });
  r('GET /api/skills/:id/export', (c) => { c.res.setHeader('content-disposition', `attachment; filename="${c.params.id}.jarvis-skill.json"`); return k.skills.export(c.params.id); });
  r('POST /api/factory', async (c) => k.factory.start(await J(c)));
  r('GET /api/factory/drafts', () => k.factory.listDrafts());
  r('POST /api/factory/drafts/:id', async (c) => k.factory.approve(c.params.id, (await J(c)).hash));
  r('DELETE /api/factory/drafts/:id', (c) => { k.factory.discard(c.params.id); return ok; });
  r('POST /api/factory/audit', () => k.factory.audit());
  r('GET /api/market', async (c) => { const items = await k.market.list(c.query.fresh === '1'); return { items, errors: k.market.errors }; });
  r('GET /api/market/:id', (c) => k.market.preview(c.params.id, c.query.source || undefined));
  r('POST /api/market/:id/install', async (c) => { const b = await J(c); return k.market.install(c.params.id, b.source, b.hash); });

  // ---- agents, tasks, automations ----
  r('GET /api/agents', () => { const st = new Map(k.db.all('SELECT agent, count(*) n, avg(ok) ok, max(ts) last FROM ai_calls WHERE agent IS NOT NULL GROUP BY agent').map((x) => [x.agent, x])), act = [...k.runner.active.values()] as any[], tools = k.tools.all(); return AGENTS.map((a) => { const s = st.get(a.id), l = act.filter((x) => x.agent === a.id); return { id: a.id, name: a.name, nl: a.name, en: a.name, desc: a.nl, descEn: a.en, icon: a.icon, tools: tools.filter((t) => a.groups.includes(t.group) || a.groups.includes('*')).map((t) => t.name), active: l.length > 0, current: l.map((x) => ({ goal: x.goal, step: x.step, since: x.since })), runs: s?.n ?? 0, okRate: s ? Math.round(100 * s.ok) : null, lastRun: s?.last ?? null }; }); });
  r('POST /api/agents/:id/run', async (c) => { const { goal } = await J(c), a = AGENTS.find((x) => x.id === c.params.id); if (!a) throw new HttpError(404, 'Deze agent bestaat niet.'); if (!goal?.trim()) throw new HttpError(400, 'Beschrijf de opdracht.'); return { task: k.tasks.start({ title: `${a.name}: ${goal.slice(0, 120)}`, kind: 'agent', agent: a.id }, async (h) => { const x = await k.runner.run({ agent: a.id, goal, signal: h.signal, emit: (e: string, d: any) => { if (e === 'tool.start') h.step(d.title); if (e === 'agent' && d.state === 'start') h.step(`${d.agent} aan het werk`); } } as any); if (!x.ok) throw new Error(x.text || 'Niet gelukt'); return { tekst: x.text }; }).id }; });
  r('GET /api/tasks', (c) => k.tasks.list({ status: c.query.status, kind: c.query.kind, limit: Number(c.query.limit) || 60 }).map(taskOut));
  r('GET /api/tasks/:id', (c) => taskOut(k.tasks.get(c.params.id)));
  r('POST /api/tasks/clear', () => ({ ok: true, removed: k.tasks.clear() }));
  r('POST /api/tasks/:id/cancel', (c) => { k.tasks.cancel(c.params.id); return ok; });
  r('GET /api/automations', () => k.automation.list().map(automationOut));
  r('GET /api/automations/meta', () => ({ events: EVENTS, recipes: RECIPES.map((x) => ({ ...x, trigger: triggerOut(x.trigger) })), tools: k.tools.all().map((t) => ({ name: t.name, nl: t.nl, params: t.params, required: t.required ?? [] })) }));
  r('POST /api/automations', async (c) => automationOut(k.automation.save(automationIn(k, await J(c)))));
  r('POST /api/automations/needs', async (c) => k.automation.needs(await J(c)));
  r('DELETE /api/automations/:id', (c) => { k.automation.remove(c.params.id); return ok; });
  r('POST /api/automations/:id/enabled', async (c) => { k.automation.setEnabled(c.params.id, !!(await J(c)).on); return ok; });
  r('POST /api/automations/:id/run', (c) => k.automation.fire(c.params.id, { handmatig: true }));
  r('GET /api/automations/:id/runs', (c) => k.automation.runs(c.params.id));

  // ---- computer, devices ----
  r('GET /api/tools', () => k.tools.all().map((t) => ({ name: t.name, group: t.group, nl: t.nl, en: t.en, desc: t.desc, params: t.params, required: t.required ?? [], readonly: !!t.readonly })));
  r('POST /api/tools/:name', async (c) => { const x = await k.tools.call(c.params.name, (await J(c)).args ?? {}, tctx(life.signal)); return x.ok ? { ok: true, value: x.data ?? x.output, ms: x.ms } : { ok: false, error: x.error, denied: x.denied, ms: x.ms }; });
  r('GET /api/devices', () => k.devices.list());
  r('POST /api/devices/:id/call', async (c) => { const b = await J(c); try { const v = await k.devices.call(c.params.id, b.tool, b.args ?? {}, life.signal); k.audit.add('user', 'device.call', `${c.params.id} ${b.tool}`); return { ok: true, value: v }; } catch (e) { return { ok: false, error: errMsg(e) }; } });
  r('DELETE /api/devices/:id', (c) => { const s = k.db.get('SELECT session_id FROM devices WHERE id=?', c.params.id)?.session_id; if (s) { k.auth.revoke(s); k.devices.dropSession(s); dropSockets(s); } return ok; });

  // ---- servers ----
  r('GET /api/servers', () => k.servers.list());
  r('POST /api/servers/probe', async (c) => { const b = await J(c); return { fingerprint: await k.servers.probe(String(b.host ?? ''), Number(b.port) || 22) }; });
  r('POST /api/servers/key', async (c) => k.servers.prepareKey(String((await J(c)).name ?? 'server')));
  r('POST /api/servers', async (c) => { const b = await J(c); return k.servers.save({ id: b.id || undefined, name: b.name, kind: b.kind, host: b.host, port: b.port ? Number(b.port) : undefined, user: b.user, password: b.password || undefined, privateKey: b.privateKey || undefined, passphrase: b.passphrase || undefined, keyRef: b.keyRef || undefined, sudo: b.sudoPassword === undefined ? undefined : b.sudoPassword, hostKey: b.fingerprint || b.hostKey || undefined, enabled: b.enabled, options: b.options }); });
  r('GET /api/servers/:id', (c) => { const s = k.servers.view(k.servers.row(c.params.id)); return { ...s, metrics: k.servers.history(s.id, Number(c.query.hours) || 24), alerts: k.servers.alerts(s.id) }; });
  r('DELETE /api/servers/:id', (c) => { k.servers.remove(c.params.id); return ok; });
  r('POST /api/servers/:id/refresh', async (c) => { await k.servers.poll(c.params.id); return k.servers.view(k.servers.row(c.params.id)); });
  r('GET /api/servers/:id/services', (c) => k.servers.services(c.params.id, c.query.q ?? ''));
  r('GET /api/servers/:id/containers', (c) => k.servers.containers(c.params.id));
  r('GET /api/servers/:id/logs', (c) => k.servers.logs(c.params.id, { unit: c.query.unit || undefined, lines: Number(c.query.lines) || 200, errors: c.query.errors === '1' || c.query.errors === 'true' } as any));
  r('GET /api/servers/:id/network', (c) => k.servers.network(c.params.id));
  r('GET /api/servers/:id/backups', (c) => k.servers.backups(c.params.id));
  r('GET /api/servers/:id/updates', (c) => k.servers.updates(c.params.id, c.query.refresh === '1'));
  r('POST /api/servers/:id/action', async (c) => { const b = await J(c); if (!['start', 'stop', 'restart'].includes(b.action)) throw new HttpError(400, 'Onbekende actie.'); const text = await (b.kind === 'container' ? k.servers.containerAction(c.params.id, b.name, b.action) : k.servers.serviceAction(c.params.id, b.name, b.action)); k.audit.add('user', `server.${b.action}`, `${c.params.id} ${b.name}`); return { ok: true, text }; });

  // ---- integrations, projects ----
  r('GET /api/plugins/types', () => TYPES);
  r('GET /api/plugins', () => k.plugins.list());
  r('POST /api/plugins', async (c) => { const p = k.plugins.save(await J(c)); return { ...p, test: p.enabled ? await k.plugins.test(p.id) : null }; });
  r('DELETE /api/plugins/:id', (c) => { k.plugins.remove(c.params.id); return ok; });
  r('POST /api/plugins/:id/enabled', async (c) => { k.plugins.setEnabled(c.params.id, !!(await J(c)).on); return ok; });
  r('POST /api/plugins/:id/test', (c) => k.plugins.test(c.params.id));
  r('GET /api/projects', () => k.projects.list());
  r('POST /api/projects', async (c) => k.projects.start(await J(c)));
  r('GET /api/projects/:id', (c) => k.projects.get(c.params.id));
  r('DELETE /api/projects/:id', (c) => { k.projects.remove(c.params.id); return ok; });
  r('POST /api/projects/:id/check', (c) => k.projects.recheck(c.params.id));
  r('GET /api/projects/:id/files', (c) => k.projects.files(c.params.id));
  r('GET /api/projects/:id/file', (c) => ({ path: c.query.path, text: k.projects.read(c.params.id, c.query.path ?? '') }));

  // ---- voice ----
  r('GET /api/voice', () => k.voice.status());
  r('POST /api/voice/packs/:id', (c) => k.voice.install(c.params.id));
  r('DELETE /api/voice/packs/:id', (c) => { k.voice.remove(c.params.id); return ok; });
  r('POST /api/voice/transcribe', async (c) => k.voice.transcribe(unwav(await c.raw(20 << 20)), c.query.lang || undefined));
  r('POST /api/voice/speak', async (c) => { const b = await J(c), a = await k.voice.speak(String(b.text ?? ''), { voice: b.voice, speed: b.speed, lang: b.lang }); c.res.writeHead(200, { 'content-type': a.type, 'content-length': a.audio.length, 'x-voice-provider': encodeURIComponent(a.provider), 'cache-control': 'no-store' }); c.res.end(a.audio); });

  // ---- levels, maintenance ----
  r('GET /api/levels', () => k.levels.view());
  r('POST /api/levels/check', () => k.levels.check());
  r('GET /api/maintenance', () => ({ health: k.maintenance.last, backups: k.maintenance.backups().map(({ path: _p, ...b }) => b), update: k.maintenance.update, managed: !!appRoot(), version: VERSION }));
  r('POST /api/maintenance/health', async () => { await k.maintenance.health(); return k.maintenance.last; });
  r('POST /api/maintenance/backup', () => k.maintenance.backup('handmatig'));
  r('POST /api/maintenance/restore', async (c) => { k.maintenance.restore((await J(c)).id); return ok; });
  r('POST /api/maintenance/export', async (c) => { const b = k.maintenance.export((await J(c)).password); c.res.writeHead(200, { 'content-type': 'application/octet-stream', 'content-length': b.length, 'content-disposition': `attachment; filename="jarvis-${new Date().toISOString().slice(0, 10)}.jbak"` }); c.res.end(b); });
  r('POST /api/maintenance/import', async (c) => { k.maintenance.scheduleRestore(await c.raw(1 << 30), String(c.req.headers['x-backup-password'] ? decodeURIComponent(String(c.req.headers['x-backup-password'])) : c.query.password ?? '') || undefined); return ok; });
  r('POST /api/maintenance/check-update', () => k.maintenance.checkUpdate());
  r('POST /api/maintenance/update', () => k.maintenance.installUpdate());
  r('POST /api/maintenance/rollback', () => ({ version: k.maintenance.rollback() }));
  r('POST /api/maintenance/restart', () => { k.maintenance.restart(); return ok; });
  r('GET /api/files/undo', () => k.files.undoList());
  r('POST /api/files/undo/:id', (c) => k.files.undo(c.params.id));

  // ---- sync ----
  r('POST /api/sync', async (c) => {
    const b = await c.json<any>(), since = Number(b.since) || 0, now = Date.now();
    for (const m of (b.memories ?? []).slice(0, 5000)) { if (!/^mem_[\w-]{4,40}$/.test(m?.id) || typeof m.text !== 'string') continue; const cur = k.db.get('SELECT * FROM memories WHERE id=?', m.id), at = Math.min(now, Number(m.updated_at) || now); if (cur && cur.updated_at >= at) continue; try { if (m.deleted) { if (cur) k.memory.remove(m.id, 'telefoon'); } else if (cur) k.memory.update(m.id, { text: m.text, kind: m.kind, tags: tagsIn(m.tags, m.pinned, cur.tags ? cur.tags.split(',') : []) }, 'telefoon'); else { const x = k.memory.add({ text: m.text, kind: m.kind, tags: tagsIn(m.tags, m.pinned), source: 'telefoon' }, 'telefoon'); if (x.action === 'nieuw') k.db.run('UPDATE memories SET id=? WHERE id=?', m.id, x.id); } } catch { /* refused text stays on the phone */ } }
    for (const x of (b.chats ?? []).slice(0, 500)) { if (!/^cnv_[\w-]{6,40}$/.test(x?.id) || !Array.isArray(x.messages)) continue; const cid = k.chat.ensure(x.id, String(x.title || 'Gesprek'), { origin: 'android', at: Number(x.created_at) || now }); for (const m of x.messages.slice(0, 2000)) if (/^msg_[\w-]{4,40}$/.test(m?.id) && ['user', 'assistant'].includes(m.role)) k.chat.add(cid, m.role, String(m.content ?? '').slice(0, 200_000), m.meta ?? {}, m.id, Math.min(now, Number(m.created_at) || now)); }
    const s = k.settings.all; return { now, memories: k.db.all('SELECT * FROM memories WHERE updated_at>? ORDER BY updated_at LIMIT 5000', since).map((m) => ({ ...memoryOut(m), deleted: !!m.deleted || !!m.superseded_by })), chats: k.db.all('SELECT * FROM conversations WHERE updated_at>? ORDER BY updated_at DESC LIMIT 100', since).map((x) => ({ id: x.id, title: x.title, created_at: x.created_at, updated_at: x.updated_at, messages: k.chat.messages(x.id).map((m) => ({ id: m.id, role: m.role, content: m.content, created_at: m.created_at, meta: { local: m.meta.local, model: m.meta.model, providerName: m.meta.providerName, agent: m.meta.agent } })) })), settings: { general: s.general, voice: s.voice, ui: s.ui }, skills: k.skills.list().map((x) => ({ id: x.id, name: x.name, description: x.description, icon: x.icon, enabled: x.enabled })), bots: s.ai.bots };
  });

  // ---- WebSocket ----
  const wss = new WebSocketServer({ noServer: true, maxPayload: 8 << 20 }), socks = new Map<WebSocket, string>();
  function dropSockets(sid: string | null, keep?: string): void { for (const [w, s] of socks) if ((sid === null && s !== keep && s !== 'local') || s === sid) w.close(4001, 'ingetrokken'); }
  const beat = setInterval(() => { for (const w of socks.keys()) { if ((w as any).dead) { w.terminate(); continue; } (w as any).dead = true; w.ping(); } }, 30_000); beat.unref();
  const track = (w: WebSocket, sid: string): void => { socks.set(w, sid); w.on('pong', () => { (w as any).dead = false; }); w.on('message', () => { (w as any).dead = false; }); w.on('close', () => socks.delete(w)); w.on('error', () => undefined); };
  http.onUpgrade((req, socket, head) => {
    const url = new URL(req.url ?? '/', 'http://x'), ip = (req.socket.remoteAddress ?? '').replace(/^::ffff:/, ''), loop = isLoopback(ip), enc = !!(req.socket as any).encrypted, no = (n: string): void => { socket.end(`HTTP/1.1 ${n}\r\nconnection: close\r\n\r\n`); };
    if (!http.hostAllowed(req.headers.host)) return no('421 Misdirected Request'); if (req.headers.origin && req.headers.origin !== 'null') { try { if (new URL(req.headers.origin).host !== req.headers.host) return no('403 Forbidden'); } catch { return no('403 Forbidden'); } } if (!enc && !loop && !isTailnet(ip) && !k.settings.all.network.allowPlainLan) return no('426 Upgrade Required');
    if (url.pathname === '/ws/voice') { const s = k.auth.verify(url.searchParams.get('token') ?? req.headers.authorization?.replace(/^Bearer /, ''), ip, loop); if (!s) return no('401 Unauthorized'); wss.handleUpgrade(req, socket, head, (w) => { track(w, s.id); new VoiceSession(k, w); }); return; }
    if (url.pathname !== '/ws') return no('404 Not Found');
    wss.handleUpgrade(req, socket, head, (w) => {
      let off: (() => void) | null = null; const t = setTimeout(() => w.close(4003, 'geen aanmelding'), 10_000);
      w.on('error', () => undefined); w.on('close', () => { clearTimeout(t); off?.(); });
      w.on('message', (raw: Buffer, bin: boolean) => { if (bin) return; let m: any; try { m = JSON.parse(raw.toString()); } catch { return; } if (!off) { if (m.type !== 'hello') return w.close(4003, 'geen aanmelding'); const s = k.auth.verify(m.token, ip, loop); if (!s) return w.close(4001, 'ongeldig'); clearTimeout(t); track(w, s.id); off = k.bus.on('*', (e: any) => { if (PUBLIC.has(e.name) && w.readyState === 1 && w.bufferedAmount < 4 << 20) w.send(JSON.stringify({ type: 'event', name: e.name, data: e.name === 'task.update' ? taskOut(e.data) : e.data })); }); w.send(JSON.stringify({ type: 'ready', version: VERSION })); if (m.device) k.devices.attach(w, s, m.device); return; } if (m.type === 'device.result') k.devices.reply(w, m); else if (m.type === 'device.info') k.devices.info(w, m.info ?? {}); else if (m.type === 'ping') w.send('{"type":"pong"}'); });
    });
  });
  const port = await http.listen(o.port ?? net.port, o.host ?? net.host);
  return { http, port, fp: tls.fp, close: async () => { life.abort(); clearInterval(beat); for (const c of chats.values()) c.abort(); for (const w of socks.keys()) w.terminate(); await http.close(); } };
}
