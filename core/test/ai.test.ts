import { test } from 'node:test';
import assert from 'node:assert/strict';
import { base, fakeAi, tmp } from './helpers.ts';
import { classifyTask, rescueToolCall } from '../src/ai/router.ts';
import { extractJson } from '../src/lib/util.ts';
import { paramsFromName, qualityOf } from '../src/ai/modelinfo.ts';
import { fits, type Hardware } from '../src/ai/hardware.ts';

const ask = (content: string) => ({ messages: [{ role: 'user' as const, content }] });

test('taakherkenning kiest het juiste soort werk', () => {
  const k = (t: string, tools = false) => classifyTask([{ role: 'user', content: t }], tools).kind;
  assert.equal(k('hoi'), 'simple'); assert.equal(k('Schrijf een Python script dat bestanden sorteert'), 'code'); assert.equal(k('Vergelijk deze twee strategieën en leg stap voor stap uit welke afweging het beste is'), 'reasoning'); assert.equal(k('ruim mijn downloads op', true), 'agent');
  assert.equal(classifyTask([{ role: 'user', content: [{ type: 'text', text: 'wat is dit' }, { type: 'image_url', image_url: { url: 'data:' } }] }], false).kind, 'vision');
});

test('modelnamen: grootte en kwaliteit', () => { assert.equal(paramsFromName('qwen3-0.6b'), 0.6); assert.equal(paramsFromName('gemma-3-270m'), 0.27); assert.equal(paramsFromName('qwen3-coder-30b-a3b'), 30); assert.ok(qualityOf('claude-opus-5') > qualityOf('llama-3.1-8b')); assert.ok(qualityOf('qwen3.5-9b') > qualityOf('qwen3.5-0.8b')); });

test('hardware bepaalt welk lokaal model past', () => { const hw = (ramMb: number, vramMb = 0) => ({ ramMb, vramMb }) as Hardware; assert.equal(fits(2741, hw(8192)).ok, true); assert.equal(fits(16948, hw(8192)).ok, false); assert.equal(fits(5681, hw(16000, 12000)).where, 'gpu'); });

test('storing bij één aanbieder: automatisch de volgende, zonder dubbele tekst', async () => {
  const t = tmp(), b = base(t.dir), bad = await fakeAi(() => ({ text: 'half antwoord dat afbre', cut: true }), ['gpt-oss-120b']), good = await fakeAi(() => ({ text: 'Goed antwoord' }), ['llama-8b']);
  b.ai.save({ name: 'Stuk', baseUrl: bad.url, key: 'k1', priority: 100 }); b.ai.save({ name: 'Goed', baseUrl: good.url, key: 'k2' });
  let shown = ''; const r = await b.ai.chat({ ...ask('Leg uit hoe een fiets werkt en waarom hij overeind blijft tijdens het rijden'), onDelta: (d) => { shown += d; } }, { onReset: () => { shown = ''; } });
  assert.equal(r.text, 'Goed antwoord'); assert.equal(shown, 'Goed antwoord'); assert.equal(r.providerName, 'Goed'); assert.equal(r.tried.length, 1); assert.equal(good.calls[0].headers.authorization, 'Bearer k2');
  await b.ai.chat(ask('nog een keer deze uitgebreide vraag over fietsen graag')); assert.equal(bad.calls.length, 1, 'een kapotte aanbieder krijgt even rust'); await bad.close(); await good.close(); await b.close(); t.clean();
});

test('fouten geven duidelijke uitleg en limieten worden gerespecteerd', async () => {
  const t = tmp(), b = base(t.dir); await assert.rejects(b.ai.chat(ask('hoi')), /nog geen AI gekoppeld/);
  const s = await fakeAi(() => ({ status: 401, error: 'invalid api key' })); const id = b.ai.save({ name: 'X', baseUrl: s.url, key: 'fout' }); await assert.rejects(b.ai.chat(ask('hoi')), /Geen enkel AI-model/); assert.ok((await b.ai.status()).providers[0].cooldown.until > Date.now() + 60_000);
  b.ai.save({ id, key: 'nieuw' }); assert.equal((await b.ai.status()).providers[0].cooldown, null, 'na een nieuwe sleutel meteen weer proberen'); assert.ok(!JSON.stringify(await b.ai.status()).includes('nieuw'));
  b.settings.patch({ ai: { mode: 'local-only' } }); const n = s.calls.length; await assert.rejects(b.ai.chat(ask('hoi')), /alleen lokaal/); assert.equal(s.calls.length, n, 'alleen lokaal stuurt niets naar buiten'); await s.close(); await b.close(); t.clean();
});

test('tools: standaard, als tekst en bij weigering van het toolveld', async () => {
  const t = tmp(), b = base(t.dir), tools = [{ name: 'weer', description: 'weer', parameters: { type: 'object', properties: { stad: { type: 'string' } } } }];
  const s = await fakeAi((c) => (c.body.tools ? { status: 400, error: 'tools is not supported' } : { text: '{"tool":"weer","args":{"stad":"Utrecht"}}' })); b.ai.save({ name: 'X', baseUrl: s.url, key: 'k' });
  const r = await b.ai.chat({ ...ask('weer in Utrecht?'), tools }); assert.deepEqual(r.toolCalls.map((c) => [c.name, JSON.parse(c.args)]), [['weer', { stad: 'Utrecht' }]]); assert.equal(r.text, ''); await b.ai.chat({ ...ask('weer in Utrecht?'), tools }); assert.equal(s.calls.length, 3, 'de tweede keer meteen zonder toolveld');
  assert.equal(rescueToolCall('{"tool":"onbekend","args":{}}', tools), null); assert.equal(rescueToolCall('gewoon tekst', tools), null); await s.close(); await b.close(); t.clean();
});

test('feedback verschuift de modelkeuze en een vast model wint altijd', async () => {
  const t = tmp(), b = base(t.dir), s = await fakeAi(() => ({ text: 'ok' }), ['model-a-30b', 'model-b-30b']), id = b.ai.save({ name: 'X', baseUrl: s.url, key: 'k' }), top = async (h = {}) => (await b.ai.rank('chat', { tools: false, vision: false, tokens: 100 }, h))[0].m.id, first = await top(), other = first === 'model-a-30b' ? 'model-b-30b' : 'model-a-30b';
  for (let i = 0; i < 3; i++) { b.ai.vote(id, first, 'chat', -1); b.ai.vote(id, other, 'chat', 1); } assert.equal(await top(), other); b.settings.patch({ ai: { bots: { coding: { prefer: 'auto', provider: id, model: first } } } }); assert.equal(await top({ agent: 'coding' }), first); assert.equal(await top({ agent: 'research' }), other); await s.close(); await b.close(); t.clean();
});

test('JSON wordt gerepareerd of opnieuw gevraagd', async () => {
  assert.deepEqual(extractJson("Hier: ```json\n{'a': 1, b: [1,2,],}\n```"), { a: 1, b: [1, 2] }); assert.deepEqual(extractJson('<think>{"x":0}</think>{"a":"b\nc"}'), { a: 'b\nc' });
  const t = tmp(), b = base(t.dir), s = await fakeAi((_c, n) => ({ text: n === 1 ? 'Dat weet ik niet.' : n === 2 ? '{"n":"tekst"}' : '{"n":5}' })); b.ai.save({ name: 'X', baseUrl: s.url, key: 'k' });
  assert.deepEqual(await b.ai.json('Geef n', 'x', { validate: (v) => (typeof v.n === 'number' ? null : 'n moet een getal zijn') }), { n: 5 }); assert.match(JSON.stringify(s.calls[2].body.messages), /n moet een getal zijn/); await s.close(); await b.close(); t.clean();
});

test('een adres op deze computer telt niet vanzelf als lokaal', async () => {
  const t = tmp(), b = base(t.dir), s = await fakeAi(() => ({ text: 'ok' })), id = b.ai.save({ name: 'Doorgeefluik', baseUrl: s.url, key: 'k' });
  assert.equal((await b.ai.modelsOf(id))[0].local, false); const r = await b.ai.chat(ask('hoi')); assert.equal(r.local, false); await s.close(); await b.close(); t.clean();
});
