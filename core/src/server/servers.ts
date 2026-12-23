import type { Db } from '../lib/db.ts';
import type { Bus } from '../lib/bus.ts';
import type { Log } from '../lib/log.ts';
import type { Vault } from '../security/vault.ts';
import type { SettingsStore } from '../config.ts';
import { HttpError } from '../lib/http.ts';
import { errMsg, fmtBytes, fmtDuration, id, parseJson, round, truncate } from '../lib/util.ts';
import { LINUX, shellExec, type ExecOut } from '../tools/computer.ts';
import { SshPool, newKeyPair, probeHostKey, publicOf, type SshTarget } from './ssh.ts';

export interface ServerRow { id: string; name: string; kind: 'ssh' | 'local'; host: string; port: number; user: string; auth: 'key' | 'password'; secret: string | null; host_key: string | null; options: string; enabled: number; created_at: number; last_seen: number | null; last_error: string | null }
export interface BackupRule { path: string; maxAgeHours: number; minMb: number }
interface Secret { password?: string; privateKey?: string; passphrase?: string; sudo?: string }

export interface Status {
  os: string; host: string; kernel: string; uptime: string; uptimeSec: number; cpus: number; cpu: number; load: number[]; ram: { total: number; used: number; percent: number }; swap: { total: number; used: number };
  disks: { mount: string; fs: string; total: number; used: number; percent: number; inodes: number }[]; net: { rx: number; tx: number }; temp: number | null; failed: string[]; docker: { total: number; running: number; unhealthy: string[]; stopped: string[] } | null;
  reboot: boolean; top: { pid: number; cpu: number; mem: number; name: string }[]; ts: number;
}
/** One POSIX sh script, one round trip, nothing installed on the server. */
const PROBE = `export LC_ALL=C
echo @os; (. /etc/os-release 2>/dev/null; echo "$PRETTY_NAME"); hostname; uname -r; cat /proc/uptime; nproc
echo @cpu1; head -1 /proc/stat; echo @net1; cat /proc/net/dev; sleep 0.6; echo @cpu2; head -1 /proc/stat; echo @net2; cat /proc/net/dev
echo @mem; grep -E '^(MemTotal|MemAvailable|SwapTotal|SwapFree):' /proc/meminfo
echo @load; cat /proc/loadavg
echo @disk; df -kPT -x tmpfs -x devtmpfs -x overlay -x squashfs -x efivarfs 2>/dev/null | tail -n +2
echo @inode; df -iP -x tmpfs -x devtmpfs -x overlay -x squashfs 2>/dev/null | tail -n +2
echo @temp; cat /sys/class/thermal/thermal_zone*/temp 2>/dev/null | sort -rn | head -1
echo @failed; systemctl list-units --failed --no-legend --plain 2>/dev/null | awk '{print $1}'
echo @reboot; [ -f /var/run/reboot-required ] && echo ja
echo @top; ps -eo pid=,pcpu=,pmem=,comm= --sort=-pcpu 2>/dev/null | head -8
echo @docker; command -v docker >/dev/null 2>&1 && (docker ps -a --format '{{.Names}}|{{.State}}|{{.Status}}' 2>/dev/null || sudo -n docker ps -a --format '{{.Names}}|{{.State}}|{{.Status}}' 2>/dev/null) && echo @dockerok
true
`;
export function parseStatus(out: string): Status {
  const sec: Record<string, string[]> = {}; let cur = '';
  for (const l of out.split('\n')) { if (/^@\w+$/.test(l)) { cur = l.slice(1); sec[cur] = []; } else if (cur && l.trim()) sec[cur].push(l); }
  if (!sec.os || !sec.mem?.length) throw new Error('De server gaf geen bruikbare statusgegevens (alleen Linux wordt ondersteund).');
  const cpu = (k: string) => { const n = (sec[k]?.[0] ?? '').split(/\s+/).slice(1, 9).map(Number); return { idle: (n[3] ?? 0) + (n[4] ?? 0), total: n.reduce((a, b) => a + b, 0) }; }, a = cpu('cpu1'), b = cpu('cpu2');
  const net = (k: string) => (sec[k] ?? []).slice(2).map((l) => l.trim().split(/[:\s]+/)).filter((c) => !/^(lo|docker|br-|veth|virbr)/.test(c[0])).reduce((s, c) => ({ rx: s.rx + (+c[1] || 0), tx: s.tx + (+c[9] || 0) }), { rx: 0, tx: 0 }), n1 = net('net1'), n2 = net('net2');
  const mem = Object.fromEntries(sec.mem.map((l) => { const m = /^(\w+):\s+(\d+)/.exec(l)!; return [m[1], +m[2] * 1024]; })), up = +(sec.os[3]?.split(' ')[0] ?? 0), ino = new Map((sec.inode ?? []).map((l) => { const c = l.trim().split(/\s+/); return [c.slice(5).join(' '), parseInt(c[4]) || 0]; }));
  const seen = new Set<string>(), disks = (sec.disk ?? []).map((l) => l.trim().split(/\s+/)).filter((c) => c.length >= 7 && !/^\/(boot\/efi|snap)/.test(c[6]) && +c[2] > 100_000 && !seen.has(c[0]) && !!seen.add(c[0])).map((c) => { const mount = c.slice(6).join(' '), used = +c[3] * 1024, avail = +c[4] * 1024; return { mount, fs: c[1], total: +c[2] * 1024, used, percent: round((100 * used) / Math.max(1, used + avail)), inodes: ino.get(mount) ?? 0 }; });
  const dock = sec.docker && 'dockerok' in sec ? sec.docker.map((l) => l.split('|')) : null;
  return {
    os: sec.os[0] ?? 'Linux', host: sec.os[1] ?? '', kernel: sec.os[2] ?? '', uptimeSec: up, uptime: fmtDuration(up), cpus: +(sec.os[4] ?? 1), cpu: round(100 * (1 - (b.idle - a.idle) / Math.max(1, b.total - a.total))), load: (sec.load?.[0] ?? '').split(' ').slice(0, 3).map(Number),
    ram: { total: mem.MemTotal, used: mem.MemTotal - mem.MemAvailable, percent: round((100 * (mem.MemTotal - mem.MemAvailable)) / mem.MemTotal) }, swap: { total: mem.SwapTotal ?? 0, used: (mem.SwapTotal ?? 0) - (mem.SwapFree ?? 0) }, disks,
    net: { rx: Math.round(Math.max(0, n2.rx - n1.rx) / 0.6), tx: Math.round(Math.max(0, n2.tx - n1.tx) / 0.6) }, temp: sec.temp?.[0] ? round(+sec.temp[0] / 1000) : null, failed: sec.failed ?? [], reboot: !!sec.reboot?.length,
    docker: dock ? { total: dock.length, running: dock.filter((d) => d[1] === 'running').length, unhealthy: dock.filter((d) => /unhealthy|restarting/i.test(`${d[1]} ${d[2]}`)).map((d) => d[0]), stopped: dock.filter((d) => /exited|dead/.test(d[1])).map((d) => d[0]) } : null,
    top: (sec.top ?? []).map((l) => l.trim().split(/\s+/)).map((c) => ({ pid: +c[0], cpu: +c[1], mem: +c[2], name: c.slice(3).join(' ') })), ts: Date.now(),
  };
}
const UNIT = /^[\w@.:-]{1,120}$/, NAME = /^[\w][\w.-]{0,120}$/;
/** Stopping one of these cuts off access or protection, so only a restart is possible. */
const KEEP = /^(ssh|sshd|tailscaled|networking|NetworkManager|systemd-\S+|dbus|ufw|nftables|firewalld|fail2ban|crowdsec|apparmor)(\.service|\.socket)?$/;
const sh = (s: string): string => `'${s.replace(/'/g, `'\\''`)}'`;

export class Servers {
  private db: Db; private bus: Bus; private log: Log; private vault: Vault; private settings: SettingsStore; readonly pool = new SshPool();
  private latest = new Map<string, Status>(); private streak = new Map<string, number>(); private timer: NodeJS.Timeout | null = null; private polling = new Set<string>();
  notify: (title: string, body: string, level: 'info' | 'warn' | 'error', data?: any) => void = () => undefined;
  constructor(db: Db, bus: Bus, log: Log, vault: Vault, settings: SettingsStore) { this.db = db; this.bus = bus; this.log = log; this.vault = vault; this.settings = settings; }

  // ---- beheer ---------------------------------------------------------------------------------------------------
  rows(): ServerRow[] { return this.db.all('SELECT * FROM servers ORDER BY created_at'); }
  row(q: string): ServerRow {
    const all = this.rows(), n = q.trim().toLowerCase(), r = all.find((s) => s.id === q) ?? all.find((s) => s.name.toLowerCase() === n) ?? all.find((s) => s.host.toLowerCase() === n) ?? (n && !['server', 'de server', 'debian'].includes(n) ? all.find((s) => s.name.toLowerCase().includes(n)) : all[0]);
    if (!r) throw new HttpError(404, all.length ? `Server “${q}” niet gevonden. Bekend: ${all.map((s) => s.name).join(', ')}.` : 'Er is nog geen server gekoppeld. Voeg hem toe bij Servers.'); return r;
  }
  view(r: ServerRow): any { const { secret: _s, options, ...v } = r, o = parseJson<any>(options, {}); return { ...v, enabled: !!r.enabled, options: o, hasSudo: !!this.secret(r).sudo, status: this.latest.get(r.id) ?? null, online: this.latest.has(r.id) && !r.last_error, alerts: this.alerts(r.id, true) }; }
  list(): any[] { return this.rows().map((r) => this.view(r)); }
  private secret(r: ServerRow): Secret { return parseJson<Secret>(r.secret ? this.vault.get(r.secret) : null, {}); }

  probe(host: string, port = 22): Promise<string> { if (!host || !/^[\w.:-]+$/.test(host)) throw new HttpError(400, 'Vul een geldig adres in.'); return probeHostKey(host, port); }

  /** JARVIS makes its own key per server. The private part never leaves the vault. */
  prepareKey(name: string): { ref: string; publicKey: string; command: string } { const k = newKeyPair(`jarvis-${name.replace(/[^\w-]+/g, '-').slice(0, 30)}`), ref = `serverkey:${id('k', 10)}`; this.vault.set(ref, JSON.stringify({ privateKey: k.privateKey }), 'Voorbereide serversleutel'); return { ref, publicKey: k.publicKey, command: `mkdir -p ~/.ssh && chmod 700 ~/.ssh && echo '${k.publicKey}' >> ~/.ssh/authorized_keys && chmod 600 ~/.ssh/authorized_keys` }; }

  async save(i: { id?: string; name?: string; kind?: 'ssh' | 'local'; host?: string; port?: number; user?: string; password?: string; privateKey?: string; passphrase?: string; keyRef?: string; sudo?: string | null; hostKey?: string; enabled?: boolean; options?: any }): Promise<any> {
    const cur = i.id ? this.rows().find((r) => r.id === i.id) : undefined; if (i.id && !cur) throw new HttpError(404, 'Server niet gevonden.');
    const kind = i.kind ?? cur?.kind ?? 'ssh', host = (i.host ?? cur?.host ?? '').trim(), port = i.port ?? cur?.port ?? 22, user = (i.user ?? cur?.user ?? 'root').trim();
    if (kind === 'local' && !LINUX) throw new HttpError(400, 'Alleen een Linux-computer kan als lokale server worden toegevoegd.');
    if (kind === 'ssh' && (!/^[\w.:-]+$/.test(host) || host.startsWith('-'))) throw new HttpError(400, 'Vul een geldig adres in, zonder http://.');
    if (kind === 'ssh' && !/^[a-z_][\w.-]*$/i.test(user)) throw new HttpError(400, 'Vul een geldige gebruikersnaam in.');
    const hostKey = i.hostKey ?? (cur && cur.host === host && cur.port === port ? cur.host_key : null);
    if (kind === 'ssh' && !hostKey) throw new HttpError(428, 'Bevestig eerst de vingerafdruk van de server.', 'ssh_hostkey');
    const sec: Secret = cur ? this.secret(cur) : {};
    if (i.keyRef) { Object.assign(sec, parseJson<Secret>(this.vault.get(i.keyRef), {})); delete sec.password; }
    if (i.privateKey) { publicOf(i.privateKey, i.passphrase); sec.privateKey = i.privateKey; sec.passphrase = i.passphrase; delete sec.password; } if (i.password) { sec.password = i.password; delete sec.privateKey; }
    if (i.sudo === null) delete sec.sudo; else if (i.sudo) sec.sudo = i.sudo;
    if (kind === 'ssh' && !sec.password && !sec.privateKey) throw new HttpError(400, 'Kies een sleutel of vul een wachtwoord in.');
    const sid = cur?.id ?? id('srv', 10);
    if (kind === 'ssh') { const r = await this.pool.exec(`test:${sid}`, { host, port, user, password: sec.password, privateKey: sec.privateKey, passphrase: sec.passphrase, hostKey }, 'uname -s', { timeoutMs: 15_000 }); this.pool.drop(`test:${sid}`); if (!/Linux/.test(r.stdout)) throw new HttpError(400, 'Verbonden, maar dit is geen Linux-server.'); }
    this.vault.set(`server:${sid}`, JSON.stringify(sec), `Toegang tot ${i.name ?? cur?.name ?? host}`); if (i.keyRef) this.vault.delete(i.keyRef);
    this.db.run('INSERT INTO servers(id,name,kind,host,port,user,auth,secret,host_key,options,enabled,created_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?) ON CONFLICT(id) DO UPDATE SET name=excluded.name,kind=excluded.kind,host=excluded.host,port=excluded.port,user=excluded.user,auth=excluded.auth,secret=excluded.secret,host_key=excluded.host_key,options=excluded.options,enabled=excluded.enabled',
      sid, (i.name ?? cur?.name ?? host ?? 'Deze server').slice(0, 60) || 'Deze server', kind, kind === 'local' ? 'localhost' : host, port, user, sec.privateKey ? 'key' : 'password', `server:${sid}`, hostKey, JSON.stringify({ ...parseJson(cur?.options, {}), ...i.options }), (i.enabled ?? !!(cur?.enabled ?? 1)) ? 1 : 0, cur?.created_at ?? Date.now());
    this.pool.drop(sid); void this.poll(sid).catch(() => undefined); this.bus.emit('servers.changed', { id: sid });
    return this.view(this.row(sid));
  }
  remove(sid: string): void { const r = this.row(sid); this.pool.drop(r.id); this.vault.delete(`server:${r.id}`); this.db.tx(() => { for (const t of ['server_metrics', 'server_alerts']) this.db.run(`DELETE FROM ${t} WHERE server_id=?`, r.id); this.db.run('DELETE FROM servers WHERE id=?', r.id); }); this.latest.delete(r.id); this.bus.emit('servers.changed', { id: r.id }); }

  // ---- uitvoeren ---------------------------------------------------------------------------------------------------
  exec(r: ServerRow, cmd: string, o: { timeoutMs?: number; signal?: AbortSignal; input?: string; onData?: (s: string) => void } = {}): Promise<ExecOut> {
    if (r.kind === 'local') return shellExec(cmd, o);
    const s = this.secret(r), t: SshTarget = { host: r.host, port: r.port, user: r.user, password: s.password, privateKey: s.privateKey, passphrase: s.passphrase, hostKey: r.host_key };
    return this.pool.exec(r.id, t, cmd, o);
  }
  /** Uses sudo without a password when allowed, otherwise the sudo password from the vault through standard input (never on the command line). */
  async root(r: ServerRow, cmd: string, o: { timeoutMs?: number; signal?: AbortSignal; onData?: (s: string) => void } = {}): Promise<ExecOut> {
    if (r.kind === 'ssh' ? r.user === 'root' : process.getuid?.() === 0) return this.exec(r, cmd, o);
    const s = this.secret(r), pw = s.sudo ?? s.password, first = await this.exec(r, 'sudo -n true', { timeoutMs: 10_000 });
    if (first.code === 0) return this.exec(r, `sudo -n sh -c ${sh(cmd)}`, o);
    if (!pw) throw new HttpError(403, `Hiervoor zijn beheerdersrechten nodig op ${r.name}. Vul bij Servers het sudo-wachtwoord in; het wordt versleuteld bewaard.`, 'sudo');
    const x = await this.exec(r, `sudo -S -p '' sh -c ${sh(cmd)}`, { ...o, input: pw + '\n' });
    if (/incorrect password|Sorry, try again|not in the sudoers/i.test(x.stderr)) throw new HttpError(403, `Het sudo-wachtwoord voor ${r.name} klopt niet of ${r.user} mag geen beheerder zijn.`, 'sudo');
    return x;
  }
  private async text(r: ServerRow, cmd: string, o: { root?: boolean; timeoutMs?: number; signal?: AbortSignal } = {}): Promise<string> { const x = await (o.root ? this.root(r, cmd, o) : this.exec(r, cmd, o)); if (x.timedOut) throw new Error('De server deed te lang over deze opdracht.'); return x.stdout; }

  async status(q: string): Promise<Status> { const r = this.row(q); await this.poll(r.id); return this.latest.get(r.id)!; }
  async services(q: string, filter = ''): Promise<{ unit: string; active: string; sub: string; text: string }[]> {
    const o = await this.text(this.row(q), "systemctl list-units --type=service --all --no-legend --plain --no-pager 2>/dev/null");
    return o.split('\n').map((l) => l.trim().replace(/^●\s*/, '').split(/\s+/)).filter((c) => c.length >= 4 && c[1] !== 'not-found').map((c) => ({ unit: c[0], active: c[2], sub: c[3], text: c.slice(4).join(' ') })).filter((s) => !filter || `${s.unit} ${s.text}`.toLowerCase().includes(filter.toLowerCase()));
  }
  async serviceAction(q: string, unit: string, action: 'start' | 'stop' | 'restart'): Promise<string> {
    if (!UNIT.test(unit) || unit.startsWith('-')) throw new HttpError(400, 'Ongeldige servicenaam.');
    if (action === 'stop' && KEEP.test(unit)) throw new HttpError(403, `${unit} is nodig voor toegang of beveiliging en wordt niet gestopt.`);
    const r = this.row(q), x = await this.root(r, `systemctl ${action} ${sh(unit)}`, { timeoutMs: 90_000 }); if (x.code !== 0) throw new Error(`${unit} ${action}: ${truncate((x.stderr || x.stdout).trim(), 500) || `exitcode ${x.code}`}`);
    await new Promise((ok) => { setTimeout(ok, 1200); });
    const st = (await this.text(r, `systemctl is-active ${sh(unit)}`)).trim(), good = action === 'stop' ? st !== 'active' : st === 'active';
    if (!good) throw new Error(`${unit} is na ${action} niet in de verwachte toestand (${st}). Bekijk de logs.`);
    return `${unit} op ${r.name}: ${{ start: 'gestart', stop: 'gestopt', restart: 'opnieuw gestart' }[action]}, status nu ${st}.`;
  }
  async logs(q: string, o: { unit?: string; container?: string; lines?: number; errors?: boolean; grep?: string } = {}): Promise<string> {
    const r = this.row(q), n = Math.max(5, Math.min(1000, Math.round(o.lines ?? 80))); let cmd: string;
    if (o.container) { if (!NAME.test(o.container)) throw new HttpError(400, 'Ongeldige containernaam.'); return this.docker(r, `logs --tail ${n} ${sh(o.container)} 2>&1`); }
    if (o.unit && (!UNIT.test(o.unit) || o.unit.startsWith('-'))) throw new HttpError(400, 'Ongeldige servicenaam.');
    cmd = `journalctl --no-pager -o short-iso -n ${n}${o.unit ? ` -u ${sh(o.unit)}` : ''}${o.errors ? ' -p err' : ''}${o.grep ? ` --grep ${sh(o.grep.slice(0, 200))}` : ''} 2>&1`;
    const t = await this.text(r, cmd); if (!/not seeing messages from other users|No journal files were opened|insufficient permissions/i.test(t)) return t.trim() || 'Geen regels gevonden.';
    try { return (await this.text(r, cmd, { root: true })).trim(); } catch { return t.trim(); }
  }
  private async docker(r: ServerRow, args: string, timeoutMs = 60_000): Promise<string> {
    let x = await this.exec(r, `docker ${args}`, { timeoutMs }); if (x.code !== 0 && /permission denied/i.test(x.stderr + x.stdout)) x = await this.root(r, `docker ${args}`, { timeoutMs });
    if (x.code === 127) throw new HttpError(404, `Docker is niet geïnstalleerd op ${r.name}.`); if (x.code !== 0) throw new Error(truncate((x.stderr || x.stdout).trim(), 500) || `docker gaf exitcode ${x.code}`); return x.stdout;
  }
  async containers(q: string): Promise<{ name: string; image: string; state: string; status: string; ports: string }[]> { return (await this.docker(this.row(q), "ps -a --format '{{json .}}'")).split('\n').filter(Boolean).map((l) => { const j = JSON.parse(l); return { name: j.Names, image: j.Image, state: j.State, status: j.Status, ports: j.Ports }; }); }
  async containerAction(q: string, name: string, action: 'start' | 'stop' | 'restart'): Promise<string> {
    if (!NAME.test(name)) throw new HttpError(400, 'Ongeldige containernaam.'); const r = this.row(q); await this.docker(r, `${action} ${sh(name)}`, 120_000);
    const st = (await this.docker(r, `inspect -f '{{.State.Status}}' ${sh(name)}`)).trim(); if ((action === 'stop') === (st === 'running')) throw new Error(`${name} is na ${action} niet in de verwachte toestand (${st}).`);
    return `Container ${name} op ${r.name}: ${{ start: 'gestart', stop: 'gestopt', restart: 'opnieuw gestart' }[action]} (${st}).`;
  }
  async network(q: string): Promise<any> {
    const r = this.row(q), o = await this.text(r, `export LC_ALL=C; echo @addr; ip -br addr 2>/dev/null; echo @route; ip route show default 2>/dev/null; G=$(ip route show default 2>/dev/null | awk '{print $3; exit}'); echo @gw; [ -n "$G" ] && ping -c 2 -W 2 "$G" 2>&1 | tail -2; echo @inet; ping -c 3 -W 2 1.1.1.1 2>&1 | tail -2; echo @dns; getent hosts deb.debian.org | head -2; echo @resolv; grep nameserver /etc/resolv.conf; echo @ports; ss -tulnH 2>/dev/null | awk '{print $1, $5}' | sort -u | head -60; true`, { timeoutMs: 40_000 });
    const s: Record<string, string[]> = {}; let c = ''; for (const l of o.split('\n')) if (/^@\w+$/.test(l)) s[(c = l.slice(1))] = []; else if (l.trim() && c) s[c].push(l.trim());
    const ping = (k: string) => { const m = /= [\d.]+\/([\d.]+)\//.exec((s[k] ?? []).join(' ')); return m ? +m[1] : null; }, gw = ping('gw'), inet = ping('inet'), dns = !!s.dns?.length;
    const verdict = !s.route?.length ? 'Geen standaardroute: de server heeft geen netwerkuitgang.' : inet === null && gw === null && !dns ? 'De router en internet antwoorden niet op ping en namen worden niet gevonden.' : !dns ? 'Internet werkt, maar namen opzoeken (DNS) niet.' : inet === null ? 'Namen opzoeken werkt; ping naar internet wordt mogelijk geblokkeerd.' : 'Netwerk, internet en DNS werken.';
    return { oordeel: verdict, router_ms: gw, internet_ms: inet, dns_werkt: dns, adressen: s.addr, route: s.route, nameservers: s.resolv, open_poorten: s.ports };
  }
  async backups(q: string): Promise<{ path: string; ok: boolean; newest: string | null; ageHours: number | null; size: string | null; note: string }[]> {
    const r = this.row(q), rules: BackupRule[] = parseJson<any>(r.options, {}).backups ?? [], use = rules.length ? rules : ['/var/backups', '/backup', '/backups', '/mnt/backup', '/srv/backup', '/opt/backups'].map((path) => ({ path, maxAgeHours: 48, minMb: 0 }));
    const out = []; for (const b of use) {
      if (!/^\/[^\0\n]*$/.test(b.path)) continue;
      const cmd = `if [ -d ${sh(b.path)} ]; then find ${sh(b.path)} -type f -printf '%T@|%s|%p\\n' 2>/dev/null | sort -rn | head -1; else echo GEENMAP; fi`; let l = (await this.text(r, cmd)).trim(); if (!l && rules.length) l = (await this.text(r, cmd, { root: true }).catch(() => '')).trim();
      if (l === 'GEENMAP') { if (rules.length) out.push({ path: b.path, ok: false, newest: null, ageHours: null, size: null, note: 'Deze map bestaat niet.' }); continue; }
      if (!l) { out.push({ path: b.path, ok: false, newest: null, ageHours: null, size: null, note: 'De map is leeg of niet leesbaar.' }); continue; }
      const [t, s, ...p] = l.split('|'), age = round((Date.now() / 1000 - +t) / 3600), small = +s < b.minMb * 1048576, old = age > b.maxAgeHours;
      out.push({ path: b.path, ok: !small && !old, newest: p.join('|'), ageHours: age, size: fmtBytes(+s), note: old ? `Nieuwste bestand is ${round(age / 24)} dagen oud.` : small ? 'Nieuwste bestand is kleiner dan verwacht.' : 'In orde.' });
    }
    return out;
  }
  async updates(q: string, refresh = false): Promise<{ count: number; security: number; packages: { name: string; from: string; to: string; security: boolean }[]; refreshed: boolean; reboot: boolean }> {
    const r = this.row(q); if (refresh) { const x = await this.root(r, 'DEBIAN_FRONTEND=noninteractive apt-get update -q', { timeoutMs: 180_000 }); if (x.code !== 0) throw new Error(`Pakketlijst vernieuwen lukt niet: ${truncate(x.stderr, 400)}`); }
    const o = await this.text(r, "LC_ALL=C apt-get -s -o Debug::NoLocking=true dist-upgrade 2>/dev/null | grep '^Inst '; [ -f /var/run/reboot-required ] && echo REBOOT; true", { timeoutMs: 60_000 });
    const packages = o.split('\n').map((l) => /^Inst (\S+) (?:\[([^\]]+)\] )?\((\S+) ([^)]*)\)/.exec(l)).filter((m) => m !== null).map((m) => ({ name: m[1], from: m[2] ?? 'nieuw', to: m[3], security: /security/i.test(m[4]) }));
    return { count: packages.length, security: packages.filter((p) => p.security).length, packages, refreshed: refresh, reboot: /^REBOOT$/m.test(o) };
  }
  /** Saves package list and /etc first, then updates, then checks that no service broke. */
  async upgrade(q: string, onData?: (s: string) => void): Promise<string> {
    const r = this.row(q), before = (await this.status(r.id)).failed, stamp = new Date().toISOString().slice(0, 19).replace(/[:T]/g, '-'), dir = `/var/backups/jarvis-${stamp}`;
    const b = await this.root(r, `mkdir -p ${dir} && chmod 700 ${dir} && dpkg --get-selections > ${dir}/pakketten.txt && tar czf ${dir}/etc.tar.gz -C / etc && tar tzf ${dir}/etc.tar.gz >/dev/null`, { timeoutMs: 180_000 }); if (b.code !== 0) throw new Error(`De back-up vooraf is mislukt, daarom is er niets bijgewerkt: ${truncate(b.stderr, 300)}`);
    const x = await this.root(r, 'DEBIAN_FRONTEND=noninteractive apt-get -y -q -o Dpkg::Options::=--force-confdef -o Dpkg::Options::=--force-confold upgrade', { timeoutMs: 1_800_000, onData }); if (x.code !== 0) throw new Error(`Bijwerken is mislukt (back-up van /etc staat in ${dir}): ${truncate((x.stderr || x.stdout).trim(), 700)}`);
    const st = await this.status(r.id), broken = st.failed.filter((f) => !before.includes(f)), left = await this.updates(r.id);
    return `${r.name} is bijgewerkt. ${left.count ? `${left.count} pakketten zijn overgeslagen.` : 'Alles is nu actueel.'} ${broken.length ? `Let op: deze services werken nu niet: ${broken.join(', ')}.` : 'Alle services draaien nog.'} ${st.reboot ? 'Een herstart is nodig.' : ''} Back-up: ${dir}`.trim();
  }
  async reboot(q: string): Promise<string> { const r = this.row(q); await this.root(r, '(sleep 2; systemctl reboot) >/dev/null 2>&1 &', { timeoutMs: 15_000 }); this.pool.drop(r.id); return `${r.name} start nu opnieuw op.`; }

  // ---- bewaken ------------------------------------------------------------------------------------------------------
  start(): void { const tick = () => { for (const r of this.rows()) if (r.enabled) void this.poll(r.id).catch(() => undefined); this.timer = setTimeout(tick, this.settings.all.server.pollSeconds * 1000); this.timer.unref(); }; this.timer = setTimeout(tick, 4000); this.timer.unref(); }
  stop(): void { if (this.timer) clearTimeout(this.timer); this.pool.close(); }

  async poll(sid: string): Promise<void> {
    if (this.polling.has(sid)) { for (let i = 0; i < 100 && this.polling.has(sid); i++) await new Promise((r) => { setTimeout(r, 200); }); if (this.latest.has(sid)) return; }
    this.polling.add(sid); const r = this.row(sid);
    try {
      const x = await this.exec(r, PROBE, { timeoutMs: 30_000 }), s = parseStatus(x.stdout); this.latest.set(sid, s);
      const root = s.disks.find((d) => d.mount === '/') ?? s.disks[0], t = Date.now();
      this.db.run('INSERT INTO server_metrics(server_id,ts,cpu,ram,disk,load,rx,tx) VALUES(?,?,?,?,?,?,?,?)', sid, t, s.cpu, s.ram.percent, root?.percent ?? null, s.load[0] ?? null, s.net.rx, s.net.tx);
      this.db.run('UPDATE servers SET last_seen=?, last_error=NULL WHERE id=?', t, sid); this.check(r, s, null); this.bus.emit('server.status', { id: sid, name: r.name, status: s });
    } catch (e) { const m = errMsg(e); this.db.run('UPDATE servers SET last_error=? WHERE id=?', m, sid); this.check(r, null, m); this.bus.emit('server.offline', { id: sid, name: r.name, error: m }); throw e; } finally { this.polling.delete(sid); }
  }
  /** A problem must be seen three times before it is reported, and be gone three times before it closes. */
  private check(r: ServerRow, s: Status | null, error: string | null): void {
    const c = this.settings.all.server, now: [string, string, 'warn' | 'error', string][] = [];
    if (error) now.push(['offline', `${r.name} is niet bereikbaar`, 'error', error]);
    if (s) {
      if (s.cpu > c.cpu) now.push(['cpu', `${r.name}: processor op ${s.cpu}%`, 'warn', s.top.slice(0, 3).map((p) => `${p.name} ${p.cpu}%`).join(', ')]);
      if (s.ram.percent > c.ram) now.push(['ram', `${r.name}: werkgeheugen op ${s.ram.percent}%`, 'warn', `${fmtBytes(s.ram.used)} van ${fmtBytes(s.ram.total)} in gebruik`]);
      for (const d of s.disks) if (d.percent > c.disk || d.inodes > c.disk) now.push([`disk:${d.mount}`, `${r.name}: schijf ${d.mount} is ${Math.max(d.percent, d.inodes)}% vol`, d.percent > c.diskCritical ? 'error' : 'warn', `Nog ${fmtBytes(d.total - d.used)} vrij`]);
      for (const f of s.failed) now.push([`svc:${f}`, `${r.name}: ${f} werkt niet`, 'error', 'De service staat op “failed”.']);
      for (const u of s.docker?.unhealthy ?? []) now.push([`ct:${u}`, `${r.name}: container ${u} is ongezond`, 'error', 'De container start steeds opnieuw of faalt zijn controle.']);
    }
    const keys = new Set(now.map((n) => n[0])), open = this.alerts(r.id, true);
    for (const [key, title, level, detail] of now) { const k = `${r.id}|${key}`, n = Math.max(0, this.streak.get(k) ?? 0) + 1; this.streak.set(k, n); if (n === 3 && !open.some((a) => a.key === key)) { this.db.run('INSERT INTO server_alerts(id,server_id,key,title,level,opened_at,detail) VALUES(?,?,?,?,?,?,?)', id('al'), r.id, key, title, level, Date.now(), detail); this.bus.emit('server.alert', { id: r.id, name: r.name, key, title, level, detail }); if (c.notify) this.notify(title, detail, level, { serverId: r.id }); } }
    for (const a of open) { if (keys.has(a.key) || (!s && a.key !== 'offline')) continue; const k = `${r.id}|${a.key}`, n = Math.min(0, this.streak.get(k) ?? 0) - 1; this.streak.set(k, n); if (n <= -3) { this.db.run('UPDATE server_alerts SET closed_at=? WHERE id=?', Date.now(), a.id); this.streak.delete(k); this.bus.emit('server.recovered', { id: r.id, name: r.name, key: a.key, title: a.title }); if (c.notify) this.notify(`Opgelost: ${a.title}`, `Duurde ${fmtDuration((Date.now() - a.opened_at) / 1000)}.`, 'info', { serverId: r.id }); } }
    for (const k of this.streak.keys()) if (k.startsWith(r.id + '|') && !keys.has(k.split('|')[1]) && !open.some((a) => a.key === k.split('|')[1])) this.streak.delete(k);
  }
  alerts(sid: string, openOnly = false): any[] { return this.db.all(`SELECT * FROM server_alerts WHERE server_id=? ${openOnly ? 'AND closed_at IS NULL' : ''} ORDER BY opened_at DESC LIMIT 100`, sid); }
  history(sid: string, hours = 24): any[] { const span = Math.min(24 * 30, Math.max(1, hours)) * 3600_000, step = Math.max(60_000, span / 240); return this.db.all('SELECT CAST(ts/? AS INTEGER)*? ts, avg(cpu) cpu, avg(ram) ram, avg(disk) disk, avg(load) load, avg(rx) rx, avg(tx) tx FROM server_metrics WHERE server_id=? AND ts>? GROUP BY 1 ORDER BY 1', step, step, sid, Date.now() - span); }
  prune(): void { this.db.run('DELETE FROM server_metrics WHERE ts<?', Date.now() - 30 * 86400_000); this.db.run('DELETE FROM server_alerts WHERE closed_at IS NOT NULL AND closed_at<?', Date.now() - 180 * 86400_000); }
}
/** Short text for chat and voice. */
export function describeStatus(name: string, s: Status): string {
  const d = s.disks.find((x) => x.mount === '/') ?? s.disks[0], bad = [...s.failed.map((f) => `service ${f} werkt niet`), ...(s.docker?.unhealthy ?? []).map((c) => `container ${c} is ongezond`), ...s.disks.filter((x) => x.percent > 85).map((x) => `schijf ${x.mount} is ${x.percent}% vol`)];
  return `${name} draait ${s.uptime}. Processor ${s.cpu}%, geheugen ${s.ram.percent}%, schijf ${d ? `${d.percent}%` : 'onbekend'}.${s.docker ? ` ${s.docker.running} van ${s.docker.total} containers actief.` : ''} ${bad.length ? `Aandacht nodig: ${bad.join('; ')}.` : 'Geen problemen gevonden.'}${s.reboot ? ' Er is een herstart nodig voor updates.' : ''}`;
}
