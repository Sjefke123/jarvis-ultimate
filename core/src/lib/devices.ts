import type { WebSocket } from 'ws';
import type { Db } from './db.ts';
import type { Bus } from './bus.ts';
import { HttpError } from './http.ts';
import { id, norm, parseJson } from './util.ts';

export interface DeviceTool { name: string; desc: string; params?: any }
interface Live { ws: WebSocket; id: string; name: string; platform: string; tools: DeviceTool[]; info: any; waiting: Map<string, { ok(v: any): void; no(e: Error): void }> }
/** Paired phones and computers that offer their own tools over the secure WebSocket. */
export class Devices {
  private db: Db; private bus: Bus; private live = new Map<string, Live>();
  constructor(db: Db, bus: Bus) { this.db = db; this.bus = bus; }
  list(): any[] { return this.db.all('SELECT * FROM devices ORDER BY last_seen DESC').map((d) => { const l = this.live.get(d.id); return { id: d.id, name: d.name, platform: d.platform, online: !!l, last_seen: d.last_seen, info: l?.info ?? parseJson(d.info, {}), tools: l?.tools ?? [] }; }); }
  attach(ws: WebSocket, session: { id: string; device_name: string; platform: string }, hello: any): void {
    const did = `dev_${session.id.replace(/^ses_/, '')}`, name = String(hello.name || session.device_name).slice(0, 60), l: Live = { ws, id: did, name, platform: String(hello.platform || session.platform).slice(0, 20), info: hello.info ?? {}, tools: (Array.isArray(hello.tools) ? hello.tools : []).slice(0, 60).filter((t: any) => /^[\w.-]{2,60}$/.test(t?.name)).map((t: any) => ({ name: t.name, desc: String(t.desc ?? '').slice(0, 300), params: t.params })), waiting: new Map() };
    const old = this.live.get(did); if (old && old.ws !== ws) old.ws.close(4000, 'vervangen'); this.live.set(did, l); this.db.run('INSERT INTO devices(id,name,platform,session_id,info,last_seen) VALUES(?,?,?,?,?,?) ON CONFLICT(id) DO UPDATE SET name=excluded.name, platform=excluded.platform, info=excluded.info, last_seen=excluded.last_seen', did, name, l.platform, session.id, JSON.stringify(l.info), Date.now()); this.bus.emit('device.online', { id: did, name });
    ws.on('close', () => { if (this.live.get(did)?.ws !== ws) return; this.live.delete(did); for (const w of l.waiting.values()) w.no(new Error(`${name} verbrak de verbinding.`)); this.db.run('UPDATE devices SET last_seen=? WHERE id=?', Date.now(), did); this.bus.emit('device.offline', { id: did, name }); });
  }
  info(ws: WebSocket, info: any): void { for (const l of this.live.values()) if (l.ws === ws) { l.info = { ...l.info, ...info }; this.bus.emit('device.info', { id: l.id, info: l.info }); } }
  reply(ws: WebSocket, m: any): void { for (const l of this.live.values()) if (l.ws === ws) { const w = l.waiting.get(m.id); if (!w) return; l.waiting.delete(m.id); if (m.ok) w.ok(m.data ?? null); else w.no(new Error(String(m.error ?? 'Mislukt').slice(0, 1000))); } }
  call(q: string, tool: string, args: any, signal?: AbortSignal): Promise<any> {
    const n = norm(q ?? ''), all = [...this.live.values()], l = all.find((x) => x.id === q || norm(x.name) === n) ?? all.find((x) => n && norm(x.name).includes(n)) ?? (/telefoon|phone|mobiel/.test(n) ? all.find((x) => x.platform === 'android') : undefined) ?? (/\b(pc|computer|laptop|desktop)\b/.test(n) ? all.find((x) => x.platform !== 'android') : undefined);
    if (!l) throw new HttpError(404, `${q || 'Dit apparaat'} is nu niet verbonden.${all.length ? ` Wel verbonden: ${all.map((x) => x.name).join(', ')}.` : ''}`); if (!l.tools.some((t) => t.name === tool)) throw new HttpError(404, `${l.name} kent “${tool}” niet. Mogelijk: ${l.tools.map((t) => t.name).join(', ')}.`);
    const cid = id('call'); return new Promise((ok, no) => { const end = (f: () => void): void => { clearTimeout(t); l.waiting.delete(cid); f(); }, t = setTimeout(() => end(() => no(new Error(`${l.name} gaf geen antwoord.`))), 280_000); signal?.addEventListener('abort', () => end(() => no(new Error('Gestopt.'))), { once: true }); l.waiting.set(cid, { ok: (v) => end(() => ok(v)), no: (e) => end(() => no(e)) }); l.ws.send(JSON.stringify({ type: 'device.call', id: cid, tool, args })); });
  }
  dropSession(sid: string): void { for (const l of this.live.values()) if (l.id === `dev_${sid.replace(/^ses_/, '')}`) l.ws.close(4001, 'ingetrokken'); this.db.run('DELETE FROM devices WHERE session_id=?', sid); }
}
