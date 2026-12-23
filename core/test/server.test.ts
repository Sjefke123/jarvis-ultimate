import { test } from 'node:test';
import assert from 'node:assert/strict';
import { execFileSync, spawn } from 'node:child_process';
import { chmodSync, existsSync, mkdirSync, readFileSync, utimesSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';
import { base, tmp, until } from './helpers.ts';
import { freePort } from '../src/ai/local.ts';
import { Servers, describeStatus, parseStatus } from '../src/server/servers.ts';
import { keyPrint } from '../src/server/ssh.ts';

// Runs against a real OpenSSH server when this machine has one and the test may start it.
const SSHD = '/usr/sbin/sshd', can = existsSync(SSHD) && process.getuid?.() === 0;
async function sshd(dir: string) {
  const port = await freePort(), d = join(dir, 'sshd'); mkdirSync(d); mkdirSync('/run/sshd', { recursive: true }); execFileSync('ssh-keygen', ['-q', '-t', 'ed25519', '-N', '', '-f', join(d, 'host')]); writeFileSync(join(d, 'auth'), ''); chmodSync(join(d, 'auth'), 0o600); chmodSync(dir, 0o755);
  writeFileSync(join(d, 'cfg'), `Port ${port}\nListenAddress 127.0.0.1\nHostKey ${d}/host\nPidFile ${d}/pid\nAuthorizedKeysFile ${d}/auth\nPasswordAuthentication no\nPermitRootLogin yes\nStrictModes no\nUsePAM no\n`);
  const p = spawn(SSHD, ['-D', '-e', '-f', join(d, 'cfg')], { stdio: 'ignore' }); const print = keyPrint(Buffer.from(readFileSync(join(d, 'host.pub'), 'utf8').split(' ')[1], 'base64'));
  await until(async () => { try { (await import('node:net')).connect(port, '127.0.0.1').on('error', () => undefined).destroy(); return true; } catch { return false; } }); await new Promise((r) => { setTimeout(r, 300); });
  return { port, print, auth: join(d, 'auth'), stop: () => p.kill() };
}

test('echte SSH-server: vingerafdruk, sleutel, status, logs, services en netwerk', { skip: !can && 'geen sshd of geen root', timeout: 60_000 }, async () => {
  const t = tmp(), b = base(t.dir), s = new Servers(b.db, b.bus, b.log, b.vault, b.settings), d = await sshd(t.dir);
  try {
    assert.equal(await s.probe('127.0.0.1', d.port), d.print); const k = s.prepareKey('test'); assert.match(k.publicKey, /^ssh-ed25519 /); assert.ok(!JSON.stringify(k).includes('PRIVATE'));
    const input = { name: 'Debian', host: '127.0.0.1', port: d.port, user: 'root', keyRef: k.ref }; await assert.rejects(s.save(input), /vingerafdruk/); await assert.rejects(s.save({ ...input, hostKey: 'SHA256:verkeerd' }), /vingerafdruk van deze server is veranderd/); await assert.rejects(s.save({ ...input, hostKey: d.print }), /weigert de aanmelding/);
    writeFileSync(d.auth, k.publicKey + '\n'); const v = await s.save({ ...input, hostKey: d.print, options: { backups: [{ path: join(t.dir, 'bak'), maxAgeHours: 24, minMb: 0 }] } }); assert.ok(!JSON.stringify(s.list()).includes('PRIVATE KEY')); assert.ok(!JSON.stringify(b.db.all('SELECT * FROM servers')).includes('PRIVATE'));
    const st = await s.status('Debian'); assert.ok(st.cpus > 0 && st.ram.total > 1e8 && st.disks.length > 0 && st.uptimeSec > 0); assert.match(describeStatus('Debian', st), /Debian draait/); assert.ok(s.history(v.id).length >= 1);
    assert.equal((await s.exec(s.row('debian'), 'echo hoi; exit 3')).code, 3); assert.equal((await s.exec(s.row('debian'), 'sleep 20', { timeoutMs: 700 })).timedOut, true); assert.equal((await s.root(s.row('debian'), 'id -u')).stdout.trim(), '0');
    assert.equal((await s.backups('debian'))[0].ok, false); mkdirSync(join(t.dir, 'bak')); writeFileSync(join(t.dir, 'bak/a.tar'), 'x'); assert.equal((await s.backups('debian'))[0].ok, true); utimesSync(join(t.dir, 'bak/a.tar'), 1e9, 1e9); assert.match((await s.backups('debian'))[0].note, /dagen oud/);
    assert.ok('oordeel' in await s.network('debian')); await assert.rejects(s.serviceAction('debian', 'ssh; rm -rf /', 'restart'), /Ongeldige/); await assert.rejects(s.serviceAction('debian', 'ssh.service', 'stop'), /toegang of beveiliging/); await assert.rejects(s.containerAction('debian', '$(reboot)', 'stop'), /Ongeldige/);
    const u = await s.updates('debian'); assert.ok(Array.isArray(u.packages)); s.remove(v.id); assert.equal(b.vault.has(`server:${v.id}`), false);
  } finally { d.stop(); s.stop(); await b.close(); t.clean(); }
});

test('meldingen pas na drie metingen en weer sluiten na herstel', async () => {
  const t = tmp(), b = base(t.dir), s = new Servers(b.db, b.bus, b.log, b.vault, b.settings), seen: string[] = []; s.notify = (x) => { seen.push(x); }; b.db.run("INSERT INTO servers(id,name,kind,host,port,user,options,enabled,created_at) VALUES('a','Web','ssh','x',22,'root','{}',1,1)");
  const st = (disk: number, failed: string[] = []) => ({ cpu: 5, ram: { percent: 20, used: 1, total: 5 }, disks: [{ mount: '/', percent: disk, inodes: 1, total: 100, used: disk }], failed, docker: null, top: [] }) as any, r = s.row('a'), chk = (x: any) => (s as any).check(r, x, null);
  chk(st(97)); chk(st(97)); assert.equal(seen.length, 0); chk(st(97)); chk(st(98)); assert.equal(seen.length, 1); assert.match(seen[0], /schijf \/ is 97% vol/); chk(st(40)); chk(st(97)); chk(st(40)); chk(st(40)); assert.equal(seen.length, 1, 'geen gewapper'); chk(st(40)); assert.match(seen[1], /Opgelost/); assert.equal(s.alerts('a', true).length, 0);
  s.stop(); await b.close(); t.clean();
});

test('statusuitvoer van een andere server wordt goed gelezen', () => {
  const s = parseStatus(`@os\nDebian GNU/Linux 12 (bookworm)\nnas\n6.1.0\n90000.1 1\n4\n@cpu1\ncpu 100 0 100 800 0 0 0 0\n@net1\nh\nh\n  eth0: 1000 1 0 0 0 0 0 0 2000 1\n    lo: 9 9 0 0 0 0 0 0 9 9\n@cpu2\ncpu 150 0 150 900 0 0 0 0\n@net2\nh\nh\n  eth0: 7000 1 0 0 0 0 0 0 2600 1\n@mem\nMemTotal: 8000000 kB\nMemAvailable: 2000000 kB\n@load\n0.5 0.4 0.3 1/2 3\n@disk\n/dev/sda1 ext4 1000000 900000 100000 90% /\n@inode\n/dev/sda1 10 1 9 10% /\n@temp\n48500\n@failed\nnginx.service\n@reboot\nja\n@top\n 1 5.0 1.0 java\n@docker\nweb|running|Up 2 days (unhealthy)\ndb|exited|Exited (0)\n@dockerok\n`);
  assert.equal(s.cpu, 50); assert.equal(s.ram.percent, 75); assert.equal(s.disks[0].percent, 90); assert.equal(s.net.rx, 10000); assert.deepEqual(s.docker, { total: 2, running: 1, unhealthy: ['web'], stopped: ['db'] }); assert.equal(s.reboot, true); assert.match(describeStatus('nas', s), /nginx\.service werkt niet.*web is ongezond/); assert.throws(() => parseStatus('Windows'), /alleen Linux/);
});
