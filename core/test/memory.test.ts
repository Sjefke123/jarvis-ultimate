import { test } from 'node:test';
import assert from 'node:assert/strict';
import { base, fakeAi, tmp, until } from './helpers.ts';
import { MemoryEngine } from '../src/memory/memory.ts';
import { Learning } from '../src/memory/learning.ts';

const make = () => { const t = tmp(), b = base(t.dir), mem = new MemoryEngine(b.db, b.bus, b.log, b.settings, b.ai), learn = new Learning(b.db, b.bus, b.log, b.settings, b.ai, mem); return { ...b, mem, learn, async done() { await b.close(); t.clean(); } }; };

test('geheugen: opslaan, zoeken, dubbele en tegenstrijdige feiten', async () => {
  const x = make(), save = (s: string) => { const c = x.mem.parseCommand(s); assert.equal(c?.op, 'save', s); return x.mem.add((c as any).m); };
  save('Onthoud dat mijn favoriete kleur blauw is'); save('Jarvis, onthoud: mijn server draait op Debian 12'); save('remember that my cat is called Minoes'); for (let i = 0; i < 30; i++) x.mem.add({ text: `Los feit nummer ${i} over onderwerp ${'abcdefghij'[i % 10]}${i}` });
  assert.match((await x.mem.search('welke kleur vind ik leuk'))[0].text, /kleur blauw/); assert.match((await x.mem.search('besturingssysteem van de server'))[0].text, /Debian/); assert.equal((await x.mem.search('kwantummechanica', { strict: true })).length, 0, 'niets verzinnen als er niets past');
  const a = save('Onthoud dat mijn auto is een Volvo'), n = save('Onthoud dat mijn auto is een Tesla'); assert.equal(n.action, 'vervangen'); assert.equal(x.mem.get(a.id).superseded_by, n.id); assert.ok(!(await x.mem.search('auto')).some((m) => /Volvo/.test(m.text))); assert.equal(save('Onthoud dat mijn auto is een Tesla').action, 'samengevoegd');
  await x.done();
});

test('geheugen: bewerken, verwijderen, terugzetten, verouderd en nooit geheimen', async () => {
  const x = make(), m = x.mem.add({ text: 'De sleutel van het schuurtje ligt onder de bloempot' }); x.mem.update(m.id, { text: 'De sleutel van het schuurtje ligt in de la' }); assert.match((await x.mem.search('schuurtje'))[0].text, /in de la/); assert.equal((await x.mem.search('bloempot', { strict: true })).length, 0); assert.equal(x.mem.historyOf(m.id).length, 2);
  x.mem.remove(m.id); assert.equal((await x.mem.search('schuurtje')).length, 0); x.mem.restore(m.id); assert.equal((await x.mem.search('schuurtje')).length, 1);
  assert.throws(() => x.mem.add({ text: 'mijn wachtwoord: Geheim123!' }), /kluis/); const s = x.mem.add({ text: 'Morgen melk kopen', kind: 'short' }); x.db.run('UPDATE memories SET valid_until=1 WHERE id=?', s.id); x.db.run('UPDATE memories SET updated_at=1, last_used=NULL WHERE id=?', m.id); assert.equal(x.mem.get(m.id).stale, true); assert.equal(x.mem.maintain().expired, 1);
  const dump = x.mem.export(), y = make(); assert.equal(y.mem.import(dump), 1); await y.done(); await x.done();
});

test('automatisch leren neemt alleen over wat echt gezegd is', async () => {
  const x = make(), s = await fakeAi(() => ({ text: JSON.stringify({ memories: [{ text: 'Werkt als elektricien', kind: 'long', slot: 'beroep' }, { text: 'Houdt van paardrijden in Frankrijk', kind: 'preference' }] }) })); x.ai.save({ name: 'X', baseUrl: s.url, key: 'k' });
  assert.equal(await x.mem.learnFrom('Ik werk als elektricien en zoek een goede multimeter', 'Prima.'), 1); assert.equal(x.mem.list().length, 1); assert.equal(await x.mem.learnFrom('Hoe hoog is de Eiffeltoren?', '330 meter'), 0); assert.equal(s.calls.length, 1, 'geen AI-aanroep als er niets persoonlijks staat'); await s.close(); await x.done();
});

test('betekenis zoeken met een embeddingmodel wordt gebruikt zodra het er is', async () => {
  const x = make(), vec = (t: string) => { const v = new Array(8).fill(0.01); if (/hond|dier|minoes|kat/i.test(t)) v[0] = 1; else v[1] = 1; return v; }; (x.ai as any).embedder = async () => ({ id: 'local/test', embed: async (t: string[]) => t.map(vec) });
  x.mem.add({ text: 'Onze hond heet Bobbie' }); x.mem.add({ text: 'De vergadering is op dinsdag' }); await until(() => x.db.all("SELECT 1 FROM memories WHERE embed_model='local/test'").length === 2); assert.match((await x.mem.search('huisdier'))[0].text, /Bobbie/); await x.done();
});

test('leren: gewoontes, werkwijzen, fouten en feedback', async () => {
  const x = make(), day = (n: number) => x.db.run('UPDATE commands SET hours=?', JSON.stringify(Array.from({ length: n }, (_, i) => ({ h: new Date().getHours(), d: `2026-01-0${i + 1}` })))); x.learn.commandSeen('controleer de server'); day(2); x.learn.commandSeen('Controleer de server!'); const s = x.learn.suggestions(); assert.equal(s.length, 1); assert.equal(s[0].kind, 'automation'); x.learn.commandSeen('controleer de server'); assert.equal(x.learn.suggestions().length, 1, 'niet twee keer hetzelfde voorstel');
  const w = x.learn.recordRun('ruim de map downloads op per type', 'files', [{ tool: 'file_list', args: '{}', ok: true }, { tool: 'fout', args: '{}', ok: false }, { tool: 'file_organize', args: '{}', ok: true }], true, ['Eerst een plan tonen']); assert.equal(x.learn.playbook('ruim map downloads op per type')?.id, w); assert.equal(x.learn.workflows()[0].steps.length, 2); assert.equal(x.learn.playbook('schrijf een gedicht over de zee'), null);
  for (let i = 0; i < 3; i++) x.learn.errorSeen('server', `Verbinding met 10.0.0.${i} mislukt na ${i}00 ms`); assert.equal(x.learn.errors().length, 1); assert.equal(x.learn.errors()[0].count, 3); assert.ok(x.learn.suggestions().some((q) => q.kind === 'error'));
  x.db.run("INSERT INTO conversations(id,title) VALUES('c','t')"); x.db.run('INSERT INTO messages VALUES(?,?,?,?,?,?)', 'm', 'c', 'assistant', 'x', JSON.stringify({ provider: 'p', model: 'm', kind: 'chat', workflow: w }), 1); x.learn.feedback('m', 1); x.learn.feedback('m', 1); assert.equal(x.db.get('SELECT score FROM model_stats').score, 1, 'dubbel klikken telt één keer'); x.learn.feedback('m', -1, 'Antwoord korter alsjeblieft'); assert.equal(x.mem.list({ kind: 'preference' }).length, 1); await x.done();
});
