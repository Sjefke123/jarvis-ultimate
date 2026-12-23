// Live check of a whole spoken conversation against a running JARVIS with voice packs installed.
// Use: JARVIS_URL=http://127.0.0.1:7700 JARVIS_TOKEN=... node core/test/voice-live.mjs
import { WebSocket } from 'ws';
const U = process.env.JARVIS_URL ?? 'http://127.0.0.1:7700', T = process.env.JARVIS_TOKEN ?? '';
async function pcm(text) {
  const r = await fetch(`${U}/api/voice/speak`, { method: 'POST', headers: { authorization: `Bearer ${T}`, 'content-type': 'application/json' }, body: JSON.stringify({ text, lang: 'nl' }) }), b = Buffer.from(await r.arrayBuffer());
  const rate = b.readUInt32LE(24), at = b.indexOf('data') + 8, n = (b.length - at) >> 1, out = Buffer.alloc(Math.floor(n * 16000 / rate) * 2);
  for (let i = 0; i < out.length / 2; i++) { const x = i * rate / 16000, k = Math.floor(x), a = b.readInt16LE(at + Math.min(k, n - 1) * 2), c = b.readInt16LE(at + Math.min(k + 1, n - 1) * 2); out.writeInt16LE(Math.round(a + (c - a) * (x - k)), i * 2); }
  return out;
}
const quiet = (ms) => Buffer.alloc(32 * ms), clips = { wake: await pcm('Hé Jarvis!'), som: await pcm('Hoeveel is twaalf plus zeven?'), stil: quiet(1500) };
async function talk(mode, parts, ms = 14000) {
  const w = new WebSocket(`${U.replace('http', 'ws')}/ws/voice?token=${T}`), got = []; let audio = 0; await new Promise((ok, no) => { w.on('open', ok); w.on('error', no); });
  let done; const end = new Promise((r) => { done = r; });
  w.on('message', (d, bin) => { if (bin) { audio += d.length; return; } const m = JSON.parse(d.toString()); if (!['level', 'delta', 'partial'].includes(m.type)) got.push(m); if (m.type === 'final' || m.type === 'answer') setTimeout(done, 2500); });
  w.send(JSON.stringify({ type: 'start', mode })); await new Promise((r) => { setTimeout(r, 1200); });
  for (const p of parts) for (let i = 0; i < p.length; i += 3200) { w.send(p.subarray(i, i + 3200)); await new Promise((r) => { setTimeout(r, 50); }); }
  if (mode === 'ptt') w.send(JSON.stringify({ type: 'end' })); await Promise.race([end, new Promise((r) => { setTimeout(r, ms); })]); w.close();
  console.log(`\n== ${mode}: ${audio} bytes geluid terug`); for (const m of got) console.log(JSON.stringify(m).slice(0, 220));
}
const which = process.argv.slice(2); const all = { ptt: [clips.som], handsfree: [quiet(400), clips.som, clips.stil], wake: [quiet(400), clips.wake, quiet(500), clips.som, clips.stil], geenwake: [quiet(400), clips.som, clips.stil] };
for (const k of which.length ? which : Object.keys(all)) await talk(k === 'geenwake' ? 'wake' : k, all[k], k === 'geenwake' ? 3000 : 14000); process.exit(0);
