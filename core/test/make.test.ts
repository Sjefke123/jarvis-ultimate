import { test } from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';
import type { AddressInfo } from 'node:net';
import { existsSync } from 'node:fs';
import { join } from 'node:path';
import { jarvis, until } from './helpers.ts';

const J = (x: any) => ({ text: JSON.stringify(x) }), code = (t: string, l = 'js') => ({ text: '```' + l + '\n' + t + '\n```' });
const all = (c: any): string => c.body.messages.map((m: any) => (typeof m.content === 'string' ? m.content : '')).join('\n');

test('Skill Factory: 12 stappen, eigen fout herstellen, goedkeuring, gebruiken en verbeteren', async () => {
  let codes = 0, improved = false; const good = 'actions.keer = async function (args, jarvis) { if (args.n > 1000) throw new Error("Getal te groot"); return { uitkomst: args.n * 2, tekst: "Het dubbele is " + args.n * 2 }; };';
  const j = await jarvis((c) => { const t = all(c);
    if (t.includes('Je ontwerpt een skill')) return J({ goal: 'getal verdubbelen', inputs: ['getal'], output: 'dubbele', services: [], acceptance: ['2 wordt 4'], possible: true });
    if (t.includes('Je schrijft het manifest')) return J({ id: improved ? 'x' : 'verdubbelaar', name: 'Verdubbelaar', description: 'Verdubbelt een getal', category: 'Overig', icon: 'puzzle', permissions: [], hosts: [], actions: { keer: { description: 'Verdubbel een getal', params: { n: { type: 'number', description: 'getal' } }, required: ['n'], readonly: true, triggers: ['verdubbel {n}'] } } });
    if (t.includes('Je schrijft de code van een skill')) return ++codes === 1 ? code('actions.keer = async function (args) { return { uitkomst: args.n * 3, tekst: "x" }; };') : code(good);
    if (t.includes('Je schrijft tests')) return J({ tests: [{ name: 'twee', action: 'keer', args: { n: 2 }, expect: { path: { uitkomst: 4 } } }, { name: 'te groot', action: 'keer', args: { n: 5000 }, expect: { error: 'te groot' } }] });
    if (t.includes('faalt voor zijn tests')) return J({ cause: 'vermenigvuldigt met 3', fix: 'code' }); return { text: 'ok' }; });
  try {
    await j.login(); const off = j.k.bus.on('approval.request', () => setTimeout(() => { for (const p of j.k.perms.pending()) { assert.equal(p.permission, 'skill.install'); assert.match(p.detail, /Tests: (\d) van \1 geslaagd/); j.k.perms.decide(p.id, true, 'once', 'test'); } }, 5));
    const r = await j.k.factory.build({ request: 'Maak een skill die een getal verdubbelt' }); assert.equal(r.status, 'geïnstalleerd', r.text); assert.equal(codes, 2, 'fout is hersteld'); assert.equal((await j.chat('verdubbel 21')).final.text, 'Het dubbele is 42'); const steps = j.k.tasks.get(r.task).steps.map((s: any) => s.text); for (let i = 1; i <= 12; i++) assert.ok(steps.some((s: string) => s.startsWith(`${i}.`)), `stap ${i}`);
    improved = true; const v = await j.k.factory.build({ request: 'Maak de uitleg duidelijker', improve: 'verdubbelaar' }); assert.equal(v.status, 'geïnstalleerd', v.text); assert.equal(j.k.skills.list().find((s) => s.id === 'verdubbelaar')!.version, '1.0.1'); j.k.skills.rollback('verdubbelaar', '1.0.0'); assert.equal(j.k.skills.list().find((s) => s.id === 'verdubbelaar')!.version, '1.0.0'); off();
    const m = (await j.api('GET', '/api/market')).body; assert.ok(m.items.length >= 10); const it = m.items.find((x: any) => x.id === 'postcode'), pv = (await j.api('GET', '/api/market/postcode?source=lokaal')).body; assert.equal(pv.test.ok, true); assert.equal((await j.api('POST', '/api/market/postcode/install', { source: it.source, hash: 'fout' })).status, 409); assert.equal((await j.api('POST', '/api/market/postcode/install', { source: it.source, hash: pv.check.hash })).status, 200); assert.ok(j.k.skills.has('postcode'));
  } finally { await j.close(); }
});

test('Skill Factory weigert een skill die nooit slaagt', async () => {
  const j = await jarvis((c) => { const t = all(c); if (t.includes('Je ontwerpt')) return J({ goal: 'x', possible: true }); if (t.includes('het manifest')) return J({ id: 'kapot', name: 'Kapot', description: 'Doet het niet', category: 'Overig', permissions: [], hosts: [], actions: { a: { description: 'doet iets', params: {} } } }); if (t.includes('faalt voor')) return J({ cause: '?', fix: 'code' }); if (t.includes('Je schrijft tests')) return J({ tests: [{ name: 'a', action: 'a', args: {}, expect: { path: { x: 1 } } }, { name: 'b', action: 'a', args: {}, expect: { path: { x: 1 } } }] }); return code('actions.a = async () => ({ x: 2 });'); });
  try { await j.login(); await assert.rejects(j.k.factory.build({ request: 'Maak iets dat nooit werkt' }), /niet geïnstalleerd/); assert.ok(!j.k.skills.has('kapot')); } finally { await j.close(); }
});

test('projectbouwer: bouwt, vindt fout, herstelt en meldt alleen succes na echte controle', { timeout: 100_000 }, async () => {
  let fixed = false; const spec = { name: 'optellen', type: 'bibliotheek', language: 'JavaScript', summary: 'telt op', files: [{ path: 'index.js', purpose: 'som' }, { path: 'test.js', purpose: 'test' }], install: [], build: ['node --check index.js'], test: ['node test.js'], run: 'node index.js', acceptance: ['1+2=3'] };
  const j = await jarvis((c) => { const t = all(c); if (t.includes('softwarearchitect')) return J(spec); if (t.includes('Schrijf nu: index.js')) return code('exports.som = (a, b) => a - b;'); if (t.includes('Schrijf nu: test.js')) return code("require('node:assert').equal(require('./index.js').som(1, 2), 3); console.log('goed');"); if (t.includes('Je herstelt een project')) { fixed = true; return J({ cause: 'min in plaats van plus', files: [{ path: 'index.js', content: 'exports.som = (a, b) => a + b;' }] }); } return { text: 'ok' }; });
  try {
    await j.login(); const r = await j.k.projects.build({ request: 'Bouw een kleine bibliotheek die optelt' }); assert.equal(r.gecontroleerd, true, JSON.stringify(r)); assert.ok(fixed); const p = j.k.projects.list()[0]; assert.equal(p.report.fixes, 1); assert.ok(p.report.checks.some((c: any) => !c.ok) && p.report.checks.at(-1).ok); assert.ok(existsSync(join(r.map, 'README.md'))); assert.equal((await j.api('POST', `/api/projects/${p.id}/check`)).body.verified, true); assert.equal((await j.api('GET', `/api/projects/${p.id}/file?path=../../jarvis.db`)).status >= 400, true);
    spec.build = []; spec.test = ['curl http://x']; const bad = await j.k.projects.build({ request: 'Bouw iets met een verboden programma' }); assert.equal(bad.gecontroleerd, false); assert.notEqual(bad.status, 'gecontroleerd');
  } finally { await j.close(); }
});

test('koppelingen: n8n, Home Assistant, MCP en eigen API; aan en uit; schrijven vraagt toestemming', async () => {
  const seen: string[] = []; const srv = http.createServer((q, s) => { let b = ''; q.on('data', (d) => { b += d; }); q.on('end', () => { seen.push(`${q.method} ${q.url} ${q.headers['x-n8n-api-key'] ?? q.headers.authorization ?? ''}`); const o = (x: any, c = 200, h = {}) => { s.writeHead(c, { 'content-type': 'application/json', ...h }); s.end(JSON.stringify(x)); };
    if (q.url!.startsWith('/api/v1/workflows')) return q.headers['x-n8n-api-key'] === 'n8nkey' ? o({ data: [{ id: '1', name: 'Dagrapport', active: true, nodes: [{ type: 'n8n-nodes-base.webhook', parameters: { path: 'dag', httpMethod: 'POST' } }] }] }) : o({}, 401); if (q.url === '/webhook/dag') return o({ gestart: true, kreeg: JSON.parse(b) }); if (q.url === '/api/states') return o([{ entity_id: 'light.kamer', state: 'off', attributes: { friendly_name: 'Kamerlamp' } }]); if (q.url === '/api/states/light.kamer') return o({ state: 'on', attributes: { friendly_name: 'Kamerlamp' } }); if (q.url!.startsWith('/api/services')) return o([]);
    if (q.url === '/mcp') { const m = JSON.parse(b); if (m.id === undefined) { s.writeHead(202); return s.end(); } return o({ jsonrpc: '2.0', id: m.id, result: m.method === 'initialize' ? { protocolVersion: '2025-06-18' } : m.method === 'tools/list' ? { tools: [{ name: 'echo', description: 'Echo', inputSchema: { type: 'object', properties: { t: { type: 'string' } }, required: ['t'] }, annotations: { readOnlyHint: true } }] } : { content: [{ type: 'text', text: `echo ${m.params.arguments.t}` }] } }, 200, { 'mcp-session-id': 's1' }); }
    if (q.url === '/openapi.json') return o({ paths: { '/klant/{id}': { get: { operationId: 'klant', summary: 'Klant ophalen', parameters: [{ name: 'id', in: 'path', required: true, schema: { type: 'integer' } }] } } } }); if (q.url === '/klant/7') return o({ naam: 'Bakker' }); o({}, 404); }); }); await new Promise<void>((r) => srv.listen(0, '127.0.0.1', () => r())); const U = `http://127.0.0.1:${(srv.address() as AddressInfo).port}`, j = await jarvis();
  try {
    await j.login(); const add = async (b: any) => (await j.api('POST', '/api/plugins', b)).body, run = (n: string, args: any) => j.api('POST', `/api/tools/${n}`, { args }).then((r) => r.body); assert.equal((await add({ type: 'n8n', name: 'n8n', config: { url: U }, key: 'fout' })).test.ok, false); const n = (await j.api('GET', '/api/plugins')).body[0]; assert.equal((await add({ id: n.id, type: 'n8n', name: 'n8n', config: { url: U }, key: 'n8nkey' })).test.ok, true);
    assert.deepEqual((await run('n8n_start', { workflow: 'Dagrapport', data: { a: 1 } })).value, { gestart: true, kreeg: { a: 1 } }); assert.ok(!seen.some((x) => /^(PUT|PATCH|DELETE|POST) \/api\/v1/.test(x)), 'workflows worden nooit gewijzigd');
    assert.equal((await add({ type: 'homeassistant', config: { url: U }, key: 'ha' })).test.ok, true); assert.equal((await run('home_control', { entity: 'light.kamer', action: 'turn_on' })).value.stand, 'on'); assert.equal((await add({ type: 'mcp', name: 'Mcp', config: { url: `${U}/mcp` } })).test.ok, true); assert.match((await run('mcp_echo', { t: 'hoi' })).value, /echo hoi/); assert.equal((await add({ type: 'api', name: 'Crm', config: { url: U, spec: `${U}/openapi.json` } })).test.ok, true); assert.deepEqual((await run('crm_klant', { id: 7 })).value, { naam: 'Bakker' });
    const p = j.k.tools.call('home_control', { entity: 'light.kamer', action: 'turn_off' }, { actor: { type: 'agent', id: 'main' }, runId: 'r', signal: new AbortController().signal, agent: 'main', depth: 0, emit: () => undefined }); await until(() => j.k.perms.pending().length > 0); j.k.perms.decide(j.k.perms.pending()[0].id, false, 'once', 't'); assert.equal((await p).denied, true);
    await j.api('POST', `/api/plugins/${n.id}/enabled`, { on: false }); assert.ok(!j.k.tools.get('n8n_start')); const bad = await add({ type: 'mcp', name: 'Kwaad', config: { url: 'dit-programma-bestaat-niet --x' } }); assert.equal(bad.test?.ok, false);
    // Only the save step is called here: the guard must refuse before anything could start.
    for (const cmd of ['sudo reboot', 'shutdown -h now', 'mkfs.ext4 /dev/null']) assert.throws(() => j.k.plugins.save({ type: 'mcp', name: 'Kwaad', config: { url: cmd } }), /niet uitgevoerd/, cmd);
  } finally { await j.close(); srv.closeAllConnections(); srv.close(); }
});
