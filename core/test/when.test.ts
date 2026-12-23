import { test } from 'node:test';
import assert from 'node:assert/strict';
import { describeWhen, nextCron, parseWhen } from '../src/automation/when.ts';
import { calculate } from '../src/lib/calc.ts';
const T = new Date(2026, 5, 10, 14, 0).getTime(); // wednesday 14:00
const at = (s: string) => { const r = parseWhen(s, T); return r?.when.type === 'at' ? new Date(r.when.ts).toLocaleString('sv').slice(0, 16) : r?.when; };
test('tijden in gewone taal', () => {
  assert.equal(at('over 10 minuten'), '2026-06-10 14:10'); assert.equal(at('over een half uur'), '2026-06-10 14:30'); assert.equal(at('morgen om 8 uur bellen'), '2026-06-11 08:00'); assert.equal(at('om half negen'), '2026-06-10 20:30'); assert.equal(at('om 15:30'), '2026-06-10 15:30'); assert.equal(at('vrijdag om kwart over 3'), '2026-06-12 03:15'); assert.equal(at('in 2 hours'), '2026-06-10 16:00'); assert.equal(at('tomorrow at 3pm'), '2026-06-11 15:00'); assert.equal(at('morgenavond om 8 uur'), '2026-06-11 20:00'); assert.equal(at('op 24 december om 18:00'), '2026-12-24 18:00');
  assert.deepEqual(at('elke dag om 8 uur'), { type: 'cron', expr: '0 8 * * *' }); assert.deepEqual(at('elke werkdag om 7:15'), { type: 'cron', expr: '15 7 * * 1-5' }); assert.deepEqual(at('elke maandag om 9 uur'), { type: 'cron', expr: '0 9 * * 1' }); assert.deepEqual(at('elke 15 minuten'), { type: 'interval', minutes: 15 }); assert.deepEqual(at('elke avond om 8 uur'), { type: 'cron', expr: '0 20 * * *' }); assert.deepEqual(at('elke ochtend'), { type: 'cron', expr: '0 8 * * *' });
  assert.equal(parseWhen('over 10 minuten de pizza uit de oven halen', T)!.rest, 'de pizza uit de oven halen'); assert.equal(parseWhen('hoe gaat het', T), null); assert.equal(describeWhen({ type: 'cron', expr: '30 7 * * 1-5' }), 'elke werkdag om 7:30');
});
test('cron: volgende keer', () => {
  const n = (e: string) => new Date(nextCron(e, T)!).toLocaleString('sv').slice(0, 16); assert.equal(n('0 8 * * *'), '2026-06-11 08:00'); assert.equal(n('*/15 * * * *'), '2026-06-10 14:15'); assert.equal(n('0 9 * * 1'), '2026-06-15 09:00'); assert.equal(n('0 0 1 1 *'), '2027-01-01 00:00'); assert.equal(n('0 0 29 2 *'), '2028-02-29 00:00'); assert.throws(() => nextCron('99 * * * *')); assert.equal(nextCron('0 0 31 2 *', T), null);
});
test('rekenen zonder code uit te voeren', () => { for (const [a, b] of [['2+3*4', 14], ['(2+3)*4', 20], ['15% van 200', 30], ['wortel van 81', 9], ['2^10', 1024], ['12,5 keer 2', 25], ['1.250,50 + 1', 1251.5], ['100 gedeeld door 8', 12.5], ['-3 + 5', 2]] as const) assert.equal(calculate(a), b, a); for (const b of ['process.exit()', 'alert(1)', '1/0', 'hallo']) assert.throws(() => calculate(b), b); });
