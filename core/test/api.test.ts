import { test } from 'node:test';
import assert from 'node:assert/strict';
import { existsSync, readFileSync } from 'node:fs';
import { join } from 'node:path';
import https from 'node:https';
import { WebSocket } from 'ws';
import { jarvis, until } from './helpers.ts';
import { Core } from '../src/core.ts';
import { VERSION } from '../src/config.ts';

const ws = (url: string, hello: any): Promise<{ w: WebSocket; got: any[] }> => new Promise((ok, no) => { const w = new WebSocket(url.replace('http', 'ws') + '/ws'), got: any[] = []; w.on('open', () => w.send(JSON.stringify({ type: 'hello', ...hello }))); w.on('message', (d) => { const m = JSON.parse(d.toString()); got.push(m); if (m.type === 'ready') ok({ w, got }); }); w.on('close', (c) => no(new Error(`dicht ${c}`))); w.on('error', no); });

test('aanmelden, koppelen, sessies intrekken en geen toegang zonder token', async () => {
  const j = await jarvis(); try {
    assert.equal((await j.api('GET', '/api/hello')).body.hasOwner, false); for (const p of ['/api/status', '/api/chats', '/api/settings', '/api/secrets', '/api/tools']) assert.equal((await j.api('GET', p)).status, 401, p);
    assert.equal((await j.api('POST', '/api/setup', { password: 'kort' })).status, 400); assert.equal((await j.login()).status, 200); assert.equal((await j.api('POST', '/api/setup', { password: 'nog-een-wachtwoord' })).status, 409);
    const st = (await j.api('GET', '/api/status')).body; assert.equal(st.version, VERSION); assert.equal(st.ai.ready, true); assert.ok(st.system.ramTotalMb > 100);
    const p = (await j.api('POST', '/api/pair/start')).body; assert.match(p.link, /^jarvis:\/\/pair\?url=https/); assert.match(p.qr, /^<svg/); assert.equal((await j.api('POST', '/api/pair/finish', { code: '00000000', device: 'Dief' }, { token: 'x' })).status, 403);
    const ph = (await j.api('POST', '/api/pair/finish', { code: p.code, device: 'Telefoon', platform: 'android' }, { token: 'x' })).body; assert.ok(ph.token); assert.equal((await j.api('POST', '/api/pair/finish', { code: p.code }, { token: 'x' })).status, 403, 'code werkt maar één keer');
    const { w, got } = await ws(j.url, { token: ph.token, device: { name: 'Telefoon', platform: 'android', tools: [{ name: 'battery', desc: 'Batterij' }], info: { battery: 50 } } }); w.on('message', (d) => { const m = JSON.parse(d.toString()); if (m.type === 'device.call') w.send(JSON.stringify({ type: 'device.result', id: m.id, ok: true, data: { level: 71 } })); });
    const dev = (await j.api('GET', '/api/devices')).body; assert.equal(dev[0].online, true); assert.deepEqual((await j.api('POST', `/api/devices/${dev[0].id}/call`, { tool: 'battery' })).body, { ok: true, value: { level: 71 } }); assert.equal((await j.api('POST', `/api/devices/${dev[0].id}/call`, { tool: 'wissen' })).body.ok, false);
    j.k.notify('Hallo', 'wereld'); await until(() => got.some((m) => m.name === 'notification' && m.data.title === 'Hallo')); const closed = new Promise((r) => w.on('close', r)); const ses = (await j.api('GET', '/api/sessions')).body.find((s: any) => s.device === 'Telefoon'); await j.api('DELETE', `/api/sessions/${ses.id}`); assert.equal(await closed, 4001); assert.equal((await j.api('GET', '/api/status', undefined, { token: ph.token })).status, 401);
    await assert.rejects(ws(j.url, { token: 'fout' }), /4001/); const evil = new WebSocket(j.url.replace('http', 'ws') + '/ws', { origin: 'https://kwaad.nl' }); await new Promise<void>((ok) => { evil.on('error', () => ok()); evil.on('open', () => assert.fail('vreemde site mag niet verbinden')); });
  } finally { await j.close(); }
});

test('HTTPS op dezelfde poort met de vingerafdruk uit de koppelcode', async () => {
  const j = await jarvis(); try { const fp = await new Promise<string>((ok, no) => { const r = https.get({ host: '127.0.0.1', port: j.s.port, path: '/api/hello', rejectUnauthorized: false }, (x) => { ok((x.socket as any).getPeerCertificate().fingerprint256.replace(/:/g, '').toLowerCase()); x.resume(); }); r.on('error', no); }); assert.equal(fp, (await j.api('GET', '/api/hello')).body.fingerprint); } finally { await j.close(); }
});

test('gesprek met tool, goedkeuring, weigering en terugzetten', async () => {
  let dir = ''; const j = await jarvis((c) => { const last = c.body.messages.at(-1), sys = JSON.stringify(c.body.messages); if (last.role === 'tool') return { text: /niet toegestaan|geweigerd|geen toestemming/i.test(String(last.content)) ? 'Je hebt dit geweigerd.' : 'Het bestand staat klaar.' }; if (sys.includes('notitie')) return { tools: [{ name: 'file_write', args: { path: join(dir, 'notitie.txt'), content: 'hallo' } }] }; return { text: 'Goedendag, waarmee kan ik helpen vandaag?' }; }); try {
    dir = j.map; await j.login(); const a = await j.chat('Vertel eens iets aardigs over vandaag'); assert.equal(a.final.text, 'Goedendag, waarmee kan ik helpen vandaag?'); assert.ok(a.events.some((x) => x.e === 'delta')); assert.equal(a.events.find((x) => x.e === 'route')!.d.model, 'test-70b');
    const tool = j.k.tools.all().find((t) => t.group === 'files' && /write|schrijf/.test(t.name))!; assert.ok(tool, 'schrijftool'); let asked: any = null; const answer = (yes: boolean) => (e: string, d: any) => { if (e === 'approval') { asked = d; void j.api('POST', `/api/approvals/${d.id}`, { approve: yes, scope: 'once' }); } };
    const f = join(j.map, 'notitie.txt'), no = await j.chat('Schrijf een notitie met hallo erin naar notitie.txt', {}, answer(false)); assert.ok(asked, `geen goedkeuring gevraagd: ${JSON.stringify(no.events.filter((x) => x.e.startsWith('tool')))}`); assert.equal(asked.permission, 'fs.write'); assert.ok(!existsSync(f)); assert.equal(no.final.text, 'Je hebt dit geweigerd.');
    const yes = await j.chat('Schrijf een notitie met hallo erin naar notitie.txt', {}, answer(true)); assert.equal(yes.final.text, 'Het bestand staat klaar.'); assert.equal(readFileSync(f, 'utf8').trim(), 'hallo'); assert.equal(yes.final.meta.steps[0].ok, true);
    const u = (await j.api('GET', '/api/files/undo')).body; assert.ok(u.length); await j.api('POST', `/api/files/undo/${u[0].id}`); assert.ok(!existsSync(f)); const c = (await j.api('GET', `/api/chats/${yes.final.convId}`)).body; assert.equal(c.messages.length, 2); assert.equal((await j.api('POST', '/api/feedback', { messageId: yes.final.messageId, rating: 1 })).status, 200);
    assert.ok((await j.api('GET', '/api/audit')).body.verify.ok); assert.ok((await j.api('GET', '/api/stats')).body.models[0].calls >= 4);
  } finally { await j.close(); }
});

test('zelfde tool blijven aanroepen stopt vanzelf', async () => {
  const j = await jarvis(() => ({ tools: [{ name: 'calculate', args: { expression: '1+1' } }] })); try { await j.login(); const r = await j.chat('Doe een onderzoekje en blijf bezig tot het klaar is'); assert.ok(r.final); assert.ok(j.ai.calls.length <= 16, `${j.ai.calls.length} aanroepen`); } finally { await j.close(); }
});

test('stoppen tijdens een antwoord', async () => {
  const j = await jarvis(() => ({ text: 'x'.repeat(200), delayMs: 3000 })); try { await j.login(); const t = Date.now(), r = await j.chat('Vertel een heel lang verhaal over niets', {}, (e, d) => { if (e === 'run.start') void j.api('POST', '/api/chat/stop', { convId: d.convId }); }); assert.ok(Date.now() - t < 2500); assert.equal(r.final.text, 'Gestopt.'); } finally { await j.close(); }
});

test('instellingen, geheugen, zoeken, permissies en sleutels', async () => {
  const j = await jarvis(); try {
    await j.login(); assert.equal((await j.api('PATCH', '/api/settings', { ai: { mode: 'onzin' } })).status, 400); assert.equal((await j.api('PATCH', '/api/settings', { ai: { mode: 'local' } })).body.ai.mode, 'local'); await j.api('PATCH', '/api/settings', { ai: { mode: 'auto' } });
    const m = (await j.api('POST', '/api/memories', { text: 'Mijn fiets is rood', kind: 'long', tags: ['fiets'], pinned: true })).body; assert.equal(m.pinned, true); assert.deepEqual(m.tags, ['fiets']); const m2 = (await j.api('PATCH', `/api/memories/${m.id}`, { text: 'Mijn fiets is blauw', pinned: false })).body; assert.equal(m2.pinned, false); assert.deepEqual(m2.tags, ['fiets']);
    assert.ok((await j.api('GET', '/api/search?q=fiets')).body.some((x: any) => x.type === 'memory')); assert.ok((await j.api('GET', `/api/memories/${m.id}/history`)).body.length >= 1); await j.api('DELETE', `/api/memories/${m.id}`); assert.equal((await j.api('GET', '/api/memories?q=fiets')).body.length, 0);
    assert.equal((await j.api('PUT', '/api/permissions', { actor: 'agent:coding', permission: 'fs.delete', effect: 'allow' })).status, 400, 'verwijderen kan nooit vast worden toegestaan'); assert.equal((await j.api('PUT', '/api/permissions', { actor: 'agent:coding', permission: 'fs.write', effect: 'allow' })).status, 200);
    const pr = (await j.api('POST', '/api/ai/providers', { type: 'openai', name: 'Kopie', url: j.ai.url, key: 'sk-geheim-1234567890abcdef' })).body; assert.equal(pr.hasKey, true); for (const p of ['ai/providers', 'secrets', 'audit', 'logs?level=debug', 'settings']) assert.ok(!JSON.stringify((await j.api('GET', `/api/${p}`)).body).includes('geheim-123'), p); assert.ok(!readFileSync(join(j.dir, 'jarvis.db')).includes('sk-geheim-123'));
    assert.equal((await j.api('POST', `/api/ai/providers/${pr.id}/test`)).body.ok, true); assert.equal((await j.api('GET', '/api/ai/bots')).body.length, 14); assert.equal((await j.api('PUT', '/api/ai/bots/coding', { prefer: 'snel' })).status, 200); assert.equal((await j.api('GET', '/api/ai/bots')).body.find((b: any) => b.id === 'coding').config.prefer, 'snel');
  } finally { await j.close(); }
});

test('automatisering: tijd, voorwaarde, webhook, gebeurtenis en rechten', async () => {
  const j = await jarvis(); try {
    await j.login(); const mk = async (b: any) => { const r = await j.api('POST', '/api/automations', b); assert.equal(r.status, 200, JSON.stringify(r.body)); return r.body; }, titles = async () => (await j.api('GET', '/api/notifications')).body.map((n: any) => `${n.title}|${n.body}`);
    const a = await mk({ name: 'Som', trigger: { type: 'when', text: 'elke werkdag om 8 uur' }, actions: [{ type: 'tool', tool: 'calculate', args: { expression: '6*7' }, save: 'x' }, { type: 'if', if: { left: 'x.uitkomst', op: '>', right: '40' }, then: [{ type: 'notify', title: 'Groot', text: 'Het is {{x}}' }], else: [{ type: 'notify', title: 'Klein' }] }] });
    assert.equal(a.trigger.cron, '0 8 * * 1-5'); assert.ok(a.next_run > Date.now()); const run = (await j.api('POST', `/api/automations/${a.id}/run`)).body; assert.equal(run.status, 'gelukt', JSON.stringify(run)); assert.ok((await titles()).includes('Groot|Het is 42'), JSON.stringify(await titles()));
    const h = await mk({ name: 'Haak', trigger: { type: 'webhook' }, actions: [{ type: 'notify', title: 'Van n8n', text: '{{body.tekst}}' }] }); assert.equal((await j.api('POST', '/hook/onzin.x', {}, { token: 'x' })).status, 404); assert.equal((await j.api('POST', h.hook, { tekst: 'hoi' }, { token: 'x' })).status, 200); await until(async () => (await titles()).some((x: string) => x.startsWith('Van n8n')));
    j.k.automation.start(); await mk({ name: 'Bij alarm', trigger: { type: 'event', event: 'server.alert' }, actions: [{ type: 'notify', title: 'Alarm gezien' }] }); j.k.bus.emit('server.alert', { id: 's', name: 'web', key: 'disk', title: 'Schijf vol', level: 'error', detail: '' }); await until(async () => (await titles()).some((x: string) => x.startsWith('Alarm gezien')));
    assert.equal((await j.api('POST', '/api/automations', { name: 'x', trigger: { type: 'when', text: 'blabla' }, actions: [] })).status, 400); assert.equal((await j.api('GET', `/api/automations/${a.id}/runs`)).body.length, 1);
    for (const r of (await j.api('GET', '/api/automations/meta')).body.recipes) if (!['folder'].includes(r.trigger.type)) assert.equal((await j.api('POST', '/api/automations', { ...r, id: undefined, enabled: false })).status, 200, r.id);
  } finally { await j.close(); }
});

test('back-up, export met wachtwoord en terugzetten bij de volgende start', async () => {
  const j = await jarvis(); try {
    await j.login(); await j.api('POST', '/api/memories', { text: 'De code van de schuur ligt boven', kind: 'long' }); j.k.vault.set('test:x', 'geheime-waarde'); const b = (await j.api('POST', '/api/maintenance/backup')).body; assert.ok(b.id); const exp = await (await fetch(`${j.url}/api/maintenance/export`, { method: 'POST', headers: { authorization: `Bearer ${j.token}`, 'content-type': 'application/json' }, body: '{"password":"backup-wachtwoord"}' })).arrayBuffer(); const blob = Buffer.from(exp); assert.ok(!blob.includes('schuur'));
    j.k.maintenance.restart = () => undefined; assert.throws(() => j.k.maintenance.scheduleRestore(blob, 'verkeerd-ww'), /klopt niet/); assert.throws(() => j.k.maintenance.scheduleRestore(Buffer.from('onzin onzin onzin onzin onzin onzin onzin onzin onzin onzin')), /geen JARVIS-back-up/);
    await j.api('DELETE', `/api/memories/${(await j.api('GET', '/api/memories')).body[0].id}`); j.k.maintenance.scheduleRestore(blob, 'backup-wachtwoord'); await j.s.close(); await j.k.close(); const k2 = new Core(j.dir, { quiet: true }); assert.equal(k2.memory.list().length, 1); assert.equal(k2.vault.get('test:x'), 'geheime-waarde'); assert.equal(k2.db.integrity(), 'ok'); await k2.close();
  } finally { await j.close().catch(() => undefined); }
});

test('synchroniseren met de telefoon', async () => {
  const j = await jarvis(); try {
    await j.login(); await j.api('POST', '/api/memories', { text: 'Op de computer bewaard feit', kind: 'long' }); const t = Date.now(), body = { since: 0, memories: [{ id: 'mem_telefoon1', kind: 'long', text: 'Op de telefoon bewaard feit', tags: [], updated_at: t }], chats: [{ id: 'cnv_telefoon1', title: 'Onderweg', created_at: t, messages: [{ id: 'msg_tel1', role: 'user', content: 'hoi', created_at: t }, { id: 'msg_tel2', role: 'assistant', content: 'hallo', created_at: t + 1 }] }] };
    const r = (await j.api('POST', '/api/sync', body)).body; assert.equal(r.memories.length, 2); assert.equal(r.chats.length, 1); await j.api('POST', '/api/sync', body); assert.equal((await j.api('GET', '/api/chats/cnv_telefoon1')).body.messages.length, 2, 'geen dubbele berichten'); await j.api('POST', '/api/sync', { since: t, memories: [{ id: 'mem_telefoon1', text: 'x', updated_at: Date.now() + 5, deleted: true }] }); assert.equal((await j.api('GET', '/api/memories')).body.length, 1);
  } finally { await j.close(); }
});
