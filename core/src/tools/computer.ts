import { execFile, spawn } from 'node:child_process';
import { existsSync, mkdirSync, readdirSync, readFileSync, rmSync, statSync, writeFileSync } from 'node:fs';
import os from 'node:os';
import { join } from 'node:path';
import { HttpError } from '../lib/http.ts';
import { fmtBytes, fmtDuration, id, norm, round, sleep, truncate } from '../lib/util.ts';
import { battery, detectHardware, freeRamMb, powershell, run } from '../ai/hardware.ts';

export const WIN = process.platform === 'win32', MAC = process.platform === 'darwin', LINUX = process.platform === 'linux';
const quote = (s: string): string => `'${s.replace(/'/g, "''")}'`;

/** Child processes never see JARVIS keys or tokens from the environment. */
export function cleanEnv(extra: Record<string, string> = {}): NodeJS.ProcessEnv {
  const e: NodeJS.ProcessEnv = {};
  for (const [k, v] of Object.entries(process.env)) if (!/^JARVIS_|TOKEN|SECRET|PASSW|API_?KEY|CREDENTIAL|PRIVATE_KEY/i.test(k)) e[k] = v;
  return { ...e, ...extra };
}
export interface ExecOut { code: number | null; stdout: string; stderr: string; ms: number; timedOut: boolean }
/** Runs a program with limits on time and output; stops the whole process tree on timeout or cancel. */
export function exec(cmd: string, args: string[], o: { cwd?: string; timeoutMs?: number; signal?: AbortSignal; input?: string; env?: Record<string, string>; onData?: (s: string) => void; maxChars?: number; shell?: boolean } = {}): Promise<ExecOut> {
  return new Promise((ok, fail) => {
    const t0 = Date.now(), max = o.maxChars ?? 200_000; let stdout = '', stderr = '', timedOut = false;
    const p = spawn(cmd, args, { cwd: o.cwd, env: cleanEnv(o.env), windowsHide: true, detached: !WIN, shell: o.shell ?? false, stdio: ['pipe', 'pipe', 'pipe'] });
    const kill = () => { if (!p.pid) return; if (WIN) execFile('taskkill', ['/pid', String(p.pid), '/T', '/F'], () => undefined); else { try { process.kill(-p.pid, 'SIGTERM'); setTimeout(() => { try { process.kill(-p.pid!, 'SIGKILL'); } catch { /* gone */ } }, 2500).unref(); } catch { /* gone */ } } };
    const t = setTimeout(() => { timedOut = true; kill(); }, o.timeoutMs ?? 60_000);
    o.signal?.addEventListener('abort', kill, { once: true });
    p.stdout.on('data', (d) => { const s = d.toString(); if (stdout.length < max) stdout += s; o.onData?.(s); });
    p.stderr.on('data', (d) => { const s = d.toString(); if (stderr.length < max) stderr += s; o.onData?.(s); });
    p.on('error', (e: any) => { clearTimeout(t); fail(new Error(e.code === 'ENOENT' ? `${cmd} is niet geïnstalleerd.` : e.message)); });
    p.on('close', (code) => { clearTimeout(t); o.signal?.removeEventListener('abort', kill); ok({ code, stdout, stderr, ms: Date.now() - t0, timedOut }); });
    p.stdin.on('error', () => undefined); p.stdin.end(o.input ?? '');
  });
}
export const shellExec = (cmd: string, o: Parameters<typeof exec>[2] = {}): Promise<ExecOut> => (WIN ? exec('powershell.exe', ['-NoProfile', '-NonInteractive', '-ExecutionPolicy', 'Bypass', '-Command', `[Console]::OutputEncoding=[Text.Encoding]::UTF8; ${cmd}`], o) : exec(existsSync('/bin/bash') ? '/bin/bash' : '/bin/sh', ['-c', cmd], o));
export const fmtExec = (r: ExecOut): string => `${r.timedOut ? 'Gestopt: duurde te lang.\n' : ''}Exitcode ${r.code}${r.stdout ? `\n${truncate(r.stdout.trimEnd(), 9000)}` : ''}${r.stderr.trim() ? `\n[foutuitvoer]\n${truncate(r.stderr.trimEnd(), 3000)}` : ''}`;
const has = async (bin: string): Promise<boolean> => !!(await run('sh', ['-c', `command -v ${bin}`])).trim();

// ---- information ------------------------------------------------------------------------------------------------
let cpuPrev = cpuTimes();
function cpuTimes(): { idle: number; total: number } { let idle = 0, total = 0; for (const c of os.cpus()) { idle += c.times.idle; total += Object.values(c.times).reduce((a, b) => a + b, 0); } return { idle, total }; }
export async function cpuPercent(): Promise<number> { let a = cpuPrev, b = cpuTimes(); if (b.total - a.total < 300) { await sleep(400); a = b; b = cpuTimes(); } cpuPrev = b; return round(100 * (1 - (b.idle - a.idle) / Math.max(1, b.total - a.total))); }

export async function disks(): Promise<{ mount: string; total: number; free: number; used: number; percent: number }[]> {
  if (WIN) { const j = await powershell('Get-CimInstance Win32_LogicalDisk -Filter "DriveType=3" | Select-Object DeviceID,Size,FreeSpace | ConvertTo-Json -Compress'); try { return [JSON.parse(j)].flat().map((d: any) => disk(d.DeviceID, +d.Size, +d.FreeSpace)); } catch { return []; } }
  return (await run('df', ['-kP'])).split('\n').slice(1).map((l) => l.trim().split(/\s+/)).filter((c) => c.length >= 6 && c[0].startsWith('/dev/') && !c[5].startsWith('/snap') && !/\/loop/.test(c[0])).map((c) => disk(c.slice(5).join(' '), +c[1] * 1024, +c[3] * 1024)).filter((d, i, a) => a.findIndex((x) => x.total === d.total && x.free === d.free) === i);
}
const disk = (mount: string, total: number, free: number) => ({ mount, total, free, used: total - free, percent: total ? round((100 * (total - free)) / total) : 0 });

export async function gpuLoad(): Promise<{ name: string; percent: number; memUsedMb: number; memTotalMb: number; temp: number } | null> {
  const o = await run('nvidia-smi', ['--query-gpu=name,utilization.gpu,memory.used,memory.total,temperature.gpu', '--format=csv,noheader,nounits'], 4000), c = o.split('\n')[0]?.split(',').map((x) => x.trim());
  return c?.length >= 5 ? { name: c[0], percent: +c[1], memUsedMb: +c[2], memTotalMb: +c[3], temp: +c[4] } : null;
}
export async function systemStatus(dataDir: string): Promise<any> {
  const [hw, cpu, d, b, gpu] = await Promise.all([detectHardware(dataDir), cpuPercent(), disks(), battery(), gpuLoad()]), free = freeRamMb();
  return { computer: hw.hostname, systeem: hw.os, processor: `${hw.cpu} (${hw.threads} threads)`, cpu_percent: cpu, load: os.loadavg().map((x) => round(x, 2)), geheugen_totaal: fmtBytes(hw.ramMb * 1048576), geheugen_vrij: fmtBytes(free * 1048576), geheugen_percent: round(100 * (1 - free / hw.ramMb)), schijven: d.map((x) => ({ schijf: x.mount, vrij: fmtBytes(x.free), totaal: fmtBytes(x.total), percent: x.percent })), videokaart: gpu ?? hw.gpus.map((g) => g.name).join(', ') ?? null, accu: b.present ? { percent: b.level, laadt: b.charging } : null, aan_sinds: fmtDuration(os.uptime()) };
}
export interface Proc { pid: number; name: string; cpu: number; memMb: number; user?: string }
export async function processes(sort: 'cpu' | 'geheugen' = 'cpu', limit = 15, filter = ''): Promise<Proc[]> {
  let rows: Proc[];
  if (WIN) {
    const j = await powershell(`$c=(Get-CimInstance Win32_ComputerSystem).NumberOfLogicalProcessors; Get-CimInstance Win32_PerfFormattedData_PerfProc_Process | Where-Object {$_.IDProcess -ne 0 -and $_.Name -ne '_Total'} | ForEach-Object { [pscustomobject]@{p=$_.IDProcess;n=($_.Name -replace '#\\d+$','');c=[math]::Round($_.PercentProcessorTime/$c,1);m=[math]::Round($_.WorkingSetPrivate/1MB,1)} } | ConvertTo-Json -Compress`, 25_000);
    try { rows = [JSON.parse(j)].flat().map((r: any) => ({ pid: r.p, name: r.n, cpu: r.c, memMb: r.m })); } catch { rows = []; }
  } else rows = (await run('ps', ['-eo', 'pid=,user=,pcpu=,rss=,comm='])).split('\n').map((l) => /^\s*(\d+)\s+(\S+)\s+([\d.]+)\s+(\d+)\s+(.+)$/.exec(l)).filter((m) => m !== null).map((m) => ({ pid: +m[1], user: m[2], cpu: +m[3], memMb: round(+m[4] / 1024), name: m[5].split('/').pop()! }));
  const f = filter.toLowerCase();
  return rows.filter((r) => !f || r.name.toLowerCase().includes(f)).sort((a, b) => (sort === 'cpu' ? b.cpu - a.cpu || b.memMb - a.memMb : b.memMb - a.memMb)).slice(0, limit);
}
const PROTECTED = /^(system|registry|smss|csrss|wininit|winlogon|services|lsass|svchost|dwm|fontdrvhost|systemd|init|kthreadd|sshd|dbus-daemon|launchd|kernel_task|WindowServer|loginwindow|MsMpEng)(\.exe)?$/i;
export async function killProcess(pid: number): Promise<string> {
  const p = (await processes('cpu', 100_000)).find((x) => x.pid === pid);
  if (!p) throw new HttpError(404, `Proces ${pid} bestaat niet.`);
  if (pid === process.pid || pid === process.ppid || pid <= 4 || PROTECTED.test(p.name)) throw new HttpError(403, `${p.name} is een belangrijk systeemproces en wordt niet gestopt.`);
  if (WIN) await run('taskkill', ['/pid', String(pid), '/T']); else { if (!(pid > 1)) throw new Error('Ongeldig procesnummer.'); process.kill(pid, 'SIGTERM'); }
  for (let i = 0; i < 15; i++) { await sleep(200); try { process.kill(pid, 0); } catch (e: any) { if (e.code === 'ESRCH') return `${p.name} (${pid}) is gestopt.`; } }
  if (WIN) await run('taskkill', ['/pid', String(pid), '/T', '/F']); else process.kill(pid, 'SIGKILL');
  await sleep(400); try { process.kill(pid, 0); } catch { return `${p.name} (${pid}) is geforceerd gestopt.`; }
  throw new Error(`${p.name} (${pid}) reageert niet en kon niet worden gestopt.`);
}

// ---- apps and windows -----------------------------------------------------------------------------------------------
export interface App { name: string; id: string; exec?: string }
let appCache: { at: number; apps: App[] } | null = null;
export async function apps(): Promise<App[]> {
  if (appCache && Date.now() - appCache.at < 300_000) return appCache.apps;
  let list: App[] = [];
  if (WIN) { const j = await powershell('Get-StartApps | Select-Object Name,AppID | ConvertTo-Json -Compress', 20_000); try { list = [JSON.parse(j)].flat().map((a: any) => ({ name: a.Name, id: a.AppID })); } catch { /* none */ } }
  else if (MAC) list = ['/Applications', '/System/Applications', join(os.homedir(), 'Applications')].flatMap((d) => (existsSync(d) ? readdirSync(d).filter((f) => f.endsWith('.app')).map((f) => ({ name: f.slice(0, -4), id: join(d, f) })) : []));
  else for (const d of [join(os.homedir(), '.local/share/applications'), '/usr/local/share/applications', '/usr/share/applications', '/var/lib/flatpak/exports/share/applications', '/var/lib/snapd/desktop/applications']) {
    if (!existsSync(d)) continue;
    for (const f of readdirSync(d).filter((x) => x.endsWith('.desktop'))) {
      let t = ''; try { t = readFileSync(join(d, f), 'utf8').split(/\n\[/)[0]; } catch { continue; }
      const g = (k: string) => new RegExp(`^${k}=(.+)$`, 'm').exec(t)?.[1]?.trim();
      if (/^(NoDisplay|Hidden)=true/m.test(t) || !g('Exec') || list.some((a) => a.id === f)) continue;
      list.push({ name: g('Name\\[nl\\]') ?? g('Name') ?? f, id: f, exec: g('Exec')!.replace(/\s*%[a-zA-Z]/g, '').replace(/%%/g, '%') });
    }
  }
  appCache = { at: Date.now(), apps: list };
  return list;
}
const ALIAS: Record<string, string[]> = { chrome: ['google chrome', 'chromium'], browser: ['google chrome', 'firefox', 'microsoft edge', 'chromium'], verkenner: ['file explorer', 'bestandsverkenner', 'files', 'bestanden'], kladblok: ['notepad', 'text editor', 'teksteditor'], rekenmachine: ['calculator'], terminal: ['windows terminal', 'terminal', 'konsole', 'opdrachtprompt'], instellingen: ['settings', 'instellingen'], 'vs code': ['visual studio code'], vscode: ['visual studio code'], word: ['word'], excel: ['excel'], outlook: ['outlook'] };
export function matchApp(q: string, list: App[]): App | null {
  const n = norm(q), wanted = [n, ...(ALIAS[n] ?? [])];
  for (const w of wanted) { const hit = list.find((a) => norm(a.name) === w) ?? list.filter((a) => norm(a.name).startsWith(w)).sort((a, b) => a.name.length - b.name.length)[0] ?? list.filter((a) => ` ${norm(a.name)} `.includes(` ${w} `)).sort((a, b) => a.name.length - b.name.length)[0]; if (hit) return hit; }
  return list.filter((a) => n.length > 3 && norm(a.name).replace(/ /g, '').includes(n.replace(/ /g, ''))).sort((a, b) => a.name.length - b.name.length)[0] ?? null;
}
const detach = (cmd: string, args: string[]): Promise<void> => new Promise((ok, fail) => { const p = spawn(cmd, args, { detached: true, stdio: 'ignore', env: cleanEnv(), windowsHide: false }); p.once('error', fail); p.once('spawn', () => { p.unref(); ok(); }); });
export async function openApp(name: string): Promise<string> {
  const app = matchApp(name, await apps());
  if (!app) { const near = (await apps()).map((a) => a.name).filter((a) => norm(a)[0] === norm(name)[0]).slice(0, 6); throw new HttpError(404, `Ik kan de app “${name}” niet vinden.${near.length ? ` Wel gevonden: ${near.join(', ')}.` : ''}`); }
  if (WIN) await detach('explorer.exe', [`shell:AppsFolder\\${app.id}`]);
  else if (MAC) await detach('open', ['-a', app.id]);
  else if (await has('gtk-launch') && !app.id.includes('snapd')) { const r = await exec('gtk-launch', [app.id], { timeoutMs: 8000 }).catch(() => null); if (!r || (r.code !== 0 && !r.timedOut)) await detach('sh', ['-c', `exec ${app.exec}`]); }
  else await detach('sh', ['-c', `exec ${app.exec}`]);
  return `${app.name} is geopend.`;
}
export async function openUrl(raw: string): Promise<string> {
  const u = new URL(/^[a-z][\w+.-]*:/i.test(raw) ? raw : `https://${raw}`);
  if (!/^(https?|mailto|tel):$/.test(u.protocol)) throw new HttpError(400, 'Alleen web-, mail- en telefoonlinks kunnen worden geopend.');
  if (WIN) await detach('rundll32.exe', ['url.dll,FileProtocolHandler', u.href]); else if (MAC) await detach('open', [u.href]);
  else { if (!process.env.DISPLAY && !process.env.WAYLAND_DISPLAY) throw new HttpError(409, 'Deze computer heeft geen scherm. Koppel je pc of telefoon om websites te openen.'); await detach('xdg-open', [u.href]); }
  return `${u.href} is geopend.`;
}
export interface Win { id: string; title: string; app: string; pid?: number }
const WINAPI = `Add-Type -Name W -Namespace J -MemberDefinition '[DllImport("user32.dll")] public static extern bool ShowWindowAsync(System.IntPtr h,int c);[DllImport("user32.dll")] public static extern bool SetForegroundWindow(System.IntPtr h);[DllImport("user32.dll")] public static extern void keybd_event(byte k,byte s,uint f,System.UIntPtr e);[DllImport("user32.dll")] public static extern bool LockWorkStation();';`;
export async function windows(): Promise<Win[]> {
  if (WIN) { const j = await powershell('Get-Process | Where-Object {$_.MainWindowTitle} | Select-Object Id,ProcessName,MainWindowTitle | ConvertTo-Json -Compress'); try { return [JSON.parse(j)].flat().map((w: any) => ({ id: String(w.Id), pid: w.Id, app: w.ProcessName, title: w.MainWindowTitle })); } catch { return []; } }
  if (MAC) return (await run('osascript', ['-e', 'tell application "System Events" to get name of every process whose visible is true'])).split(', ').filter(Boolean).map((n) => ({ id: n.trim(), title: n.trim(), app: n.trim() }));
  if (!(await has('wmctrl'))) throw new HttpError(501, 'Installeer wmctrl om vensters te beheren (sudo apt install wmctrl).');
  return (await run('wmctrl', ['-lxp'])).split('\n').map((l) => /^(\S+)\s+\S+\s+(\d+)\s+(\S+)\s+\S+\s+(.*)$/.exec(l)).filter((m) => m !== null).map((m) => ({ id: m[1], pid: +m[2], app: m[3].split('.').pop()!, title: m[4] }));
}
export async function windowAction(q: string, action: 'focus' | 'minimaliseren' | 'maximaliseren' | 'sluiten'): Promise<string> {
  const n = norm(q), all = await windows(), w = all.find((x) => x.id === q) ?? all.find((x) => norm(x.app) === n) ?? all.find((x) => norm(x.title).includes(n) || norm(x.app).includes(n));
  if (!w) throw new HttpError(404, `Geen venster gevonden voor “${q}”.${all.length ? ` Open: ${all.map((x) => x.app).slice(0, 10).join(', ')}.` : ''}`);
  if (WIN) await powershell(action === 'sluiten' ? `(Get-Process -Id ${w.pid}).CloseMainWindow()` : `${WINAPI} $h=(Get-Process -Id ${w.pid}).MainWindowHandle; [J.W]::ShowWindowAsync($h,${action === 'minimaliseren' ? 6 : action === 'maximaliseren' ? 3 : 9}) | Out-Null; ${action === 'focus' ? '[J.W]::SetForegroundWindow($h) | Out-Null' : ''}`);
  else if (MAC) await run('osascript', ['-e', action === 'sluiten' ? `tell application "${w.app.replace(/["\\]/g, '')}" to quit` : `tell application "${w.app.replace(/["\\]/g, '')}" to activate`]);
  else await run('wmctrl', action === 'sluiten' ? ['-ic', w.id] : action === 'focus' ? ['-ia', w.id] : action === 'maximaliseren' ? ['-ir', w.id, '-b', 'add,maximized_vert,maximized_horz'] : ['-ir', w.id, '-b', 'add,hidden']);
  return `${w.app}: ${action === 'focus' ? 'naar voren gehaald' : action === 'sluiten' ? 'gevraagd om te sluiten' : action === 'maximaliseren' ? 'gemaximaliseerd' : 'geminimaliseerd'}.`;
}
export async function closeApp(name: string): Promise<string> {
  try { return await windowAction(name, 'sluiten'); } catch (e) {
    const n = norm(name).replace(/ /g, ''), p = (await processes('geheugen', 5000)).filter((x) => norm(x.name).replace(/ /g, '').includes(n) && !PROTECTED.test(x.name) && x.pid !== process.pid && (!x.user || x.user === os.userInfo().username));
    if (!p.length || n.length < 3) throw e;
    for (const x of p) { try { process.kill(x.pid, 'SIGTERM'); } catch { /* gone */ } }
    return `${p[0].name} is gesloten.`;
  }
}
export async function media(action: string, value?: number): Promise<string> {
  const keys: Record<string, number> = { 'play-pauze': 0xb3, volgende: 0xb0, vorige: 0xb1, stop: 0xb2, dempen: 0xad, harder: 0xaf, zachter: 0xae };
  if (action === 'volume' && value !== undefined) {
    const v = Math.max(0, Math.min(100, Math.round(value)));
    if (WIN) await powershell(`${WINAPI} 1..50 | ForEach-Object {[J.W]::keybd_event(0xAE,0,0,[UIntPtr]::Zero)}; 1..${Math.max(1, Math.round(v / 2))} | ForEach-Object {[J.W]::keybd_event(0xAF,0,0,[UIntPtr]::Zero)}`);
    else if (MAC) await run('osascript', ['-e', `set volume output volume ${v}`]);
    else if (await has('wpctl')) await run('wpctl', ['set-volume', '@DEFAULT_AUDIO_SINK@', `${v}%`]); else if (await has('pactl')) await run('pactl', ['set-sink-volume', '@DEFAULT_SINK@', `${v}%`]); else throw new HttpError(501, 'Geen geluidsregeling gevonden (wpctl of pactl).');
    return `Volume staat op ${v}%.`;
  }
  if (!(action in keys)) throw new HttpError(400, 'Onbekende media-actie.');
  if (WIN) await powershell(`${WINAPI} [J.W]::keybd_event(${keys[action]},0,0,[UIntPtr]::Zero); [J.W]::keybd_event(${keys[action]},0,2,[UIntPtr]::Zero)`);
  else if (/harder|zachter|dempen/.test(action)) { const d = action === 'dempen' ? null : action === 'harder' ? '5%+' : '5%-'; if (await has('wpctl')) await run('wpctl', d ? ['set-volume', '@DEFAULT_AUDIO_SINK@', d] : ['set-mute', '@DEFAULT_AUDIO_SINK@', 'toggle']); else await run('pactl', d ? ['set-sink-volume', '@DEFAULT_SINK@', action === 'harder' ? '+5%' : '-5%'] : ['set-sink-mute', '@DEFAULT_SINK@', 'toggle']); }
  else { if (!(await has('playerctl'))) throw new HttpError(501, 'Installeer playerctl om muziek te bedienen (sudo apt install playerctl).'); const r = await exec('playerctl', [{ 'play-pauze': 'play-pause', volgende: 'next', vorige: 'previous', stop: 'stop' }[action]!], { timeoutMs: 5000 }); if (r.code) throw new HttpError(409, 'Er speelt nu niets.'); }
  return { 'play-pauze': 'Afspelen/pauze omgeschakeld.', volgende: 'Volgende nummer.', vorige: 'Vorige nummer.', stop: 'Gestopt.', dempen: 'Geluid gedempt of weer aan.', harder: 'Harder gezet.', zachter: 'Zachter gezet.' }[action]!;
}
export async function lockScreen(): Promise<string> {
  if (WIN) await detach('rundll32.exe', ['user32.dll,LockWorkStation']); else if (MAC) await run('pmset', ['displaysleepnow']);
  else { const r = await exec('loginctl', ['lock-session'], { timeoutMs: 5000 }); if (r.code) throw new HttpError(501, 'Vergrendelen wordt op dit systeem niet ondersteund.'); }
  return 'De computer is vergrendeld.';
}

// ---- installing -------------------------------------------------------------------------------------------------------
export async function findPackage(q: string): Promise<{ manager: string; id: string; name: string; version?: string }[]> {
  if (!/^[\w.+@/: -]{2,80}$/.test(q)) throw new HttpError(400, 'Ongeldige programmanaam.');
  if (WIN) {
    const o = (await exec('winget', ['search', q, '--accept-source-agreements', '--source', 'winget'], { timeoutMs: 40_000 })).stdout.split(/\r?\n/), h = o.findIndex((l) => /^-{5,}/.test(l)), head = o[h - 1] ?? '', iId = head.search(/\bI[Dd]\b/), iVer = head.search(/\bVersi[eo]n?\b/);
    return h < 0 || iId < 0 ? [] : o.slice(h + 1).filter((l) => l.trim()).slice(0, 8).map((l) => ({ manager: 'winget', name: l.slice(0, iId).trim(), id: l.slice(iId, iVer).trim(), version: l.slice(iVer).trim().split(/\s+/)[0] }));
  }
  if (MAC) return (await run('brew', ['search', q], 30_000)).split('\n').filter((l) => l && !l.startsWith('==>')).slice(0, 8).map((l) => ({ manager: 'brew', id: l, name: l }));
  const apt = (await run('apt-cache', ['search', '--names-only', q], 20_000)).split('\n').filter(Boolean).map((l) => { const [i, ...n] = l.split(' - '); return { manager: 'apt', id: i, name: n.join(' - ') }; });
  return apt.sort((a, b) => Number(b.id === q) - Number(a.id === q) || a.id.length - b.id.length).slice(0, 8);
}
export async function installPackage(pid: string, onData?: (s: string) => void): Promise<string> {
  if (!/^[\w.+@/-]{2,120}$/.test(pid) || pid.startsWith('-')) throw new HttpError(400, 'Ongeldige pakketnaam.');
  const root = !WIN && process.getuid?.() === 0;
  const [cmd, args] = WIN ? ['winget', ['install', '--id', pid, '--exact', '--silent', '--accept-package-agreements', '--accept-source-agreements', '--source', 'winget']] : MAC ? ['brew', ['install', pid]] : root ? ['apt-get', ['install', '-y', pid]] : ['pkexec', ['apt-get', 'install', '-y', pid]];
  const r = await exec(cmd as string, args as string[], { timeoutMs: 900_000, onData });
  if (r.code !== 0) throw new Error(`Installeren van ${pid} is mislukt: ${truncate((r.stderr || r.stdout).trim(), 600)}`);
  // Never report success without checking that the package is really there.
  const check = WIN ? (await exec('winget', ['list', '--id', pid, '--exact', '--accept-source-agreements'], { timeoutMs: 40_000 })).stdout.toLowerCase().includes(pid.toLowerCase()) : MAC ? !!(await run('brew', ['list', '--versions', pid], 20_000)).trim() : /install ok installed/.test(await run('dpkg-query', ['-W', '-f=${Status}', pid]));
  if (!check) throw new Error(`Het installatieprogramma meldde geen fout, maar ${pid} staat niet in de lijst met geïnstalleerde programma's.`);
  appCache = null; return `${pid} is geïnstalleerd en gecontroleerd.`;
}

// ---- screen -------------------------------------------------------------------------------------------------------------
export async function screenshot(dir: string): Promise<{ path: string; bytes: number }> {
  mkdirSync(dir, { recursive: true }); const path = join(dir, `${id('scherm', 8)}.png`);
  if (WIN) await powershell(`Add-Type -AssemblyName System.Windows.Forms,System.Drawing; Add-Type -Name D -Namespace J -MemberDefinition '[DllImport("user32.dll")] public static extern bool SetProcessDPIAware();'; [J.D]::SetProcessDPIAware() | Out-Null; $b=[System.Windows.Forms.SystemInformation]::VirtualScreen; $i=New-Object System.Drawing.Bitmap $b.Width,$b.Height; $g=[System.Drawing.Graphics]::FromImage($i); $g.CopyFromScreen($b.Location,[System.Drawing.Point]::Empty,$b.Size); $i.Save(${quote(path)},[System.Drawing.Imaging.ImageFormat]::Png)`, 20_000);
  else if (MAC) await run('screencapture', ['-x', path], 10_000);
  else {
    if (!process.env.DISPLAY && !process.env.WAYLAND_DISPLAY) throw new HttpError(409, 'Deze computer heeft geen scherm waarvan een afdruk kan worden gemaakt.');
    for (const [b, a] of [['grim', [path]], ['gnome-screenshot', ['-f', path]], ['spectacle', ['-b', '-n', '-o', path]], ['scrot', ['-o', path]], ['import', ['-window', 'root', path]], ['xfce4-screenshooter', ['-f', '-s', path]]] as [string, string[]][]) { if (await has(b)) { await exec(b, a, { timeoutMs: 10_000 }).catch(() => null); if (existsSync(path)) break; } }
  }
  if (!existsSync(path) || statSync(path).size < 100) throw new HttpError(501, 'Er kon geen schermafdruk worden gemaakt. Installeer op Linux bijvoorbeeld scrot of grim.');
  // Screenshots can contain private things: keep only the last ten.
  for (const f of readdirSync(dir).filter((x) => x.startsWith('scherm_')).map((x) => join(dir, x)).sort((a, b) => statSync(b).mtimeMs - statSync(a).mtimeMs).slice(10)) rmSync(f, { force: true });
  return { path, bytes: statSync(path).size };
}

// ---- scripts --------------------------------------------------------------------------------------------------------------
export const SCRIPT: Record<string, { ext: string; cmds: string[] }> = { python: { ext: 'py', cmds: WIN ? ['py', 'python'] : ['python3', 'python'] }, node: { ext: 'mjs', cmds: ['node'] }, bash: { ext: 'sh', cmds: ['bash'] }, powershell: { ext: 'ps1', cmds: WIN ? ['powershell.exe'] : ['pwsh'] } };
export async function runScript(lang: string, code: string, o: { dir: string; cwd: string; args?: string[]; timeoutMs?: number; signal?: AbortSignal }): Promise<ExecOut> {
  const s = SCRIPT[lang]; if (!s) throw new HttpError(400, 'Kies python, node, bash of powershell.');
  mkdirSync(o.dir, { recursive: true }); const f = join(o.dir, `${id('script', 8)}.${s.ext}`); writeFileSync(f, code, { mode: 0o700 });
  try {
    for (const c of s.cmds) {
      const bin = c === 'node' ? process.execPath : c, env: Record<string, string> = c === 'node' ? { ELECTRON_RUN_AS_NODE: '1' } : {};
      try { return await exec(bin, [...(lang === 'powershell' ? ['-NoProfile', '-ExecutionPolicy', 'Bypass', '-File'] : []), f, ...(o.args ?? [])], { cwd: o.cwd, timeoutMs: o.timeoutMs ?? 120_000, signal: o.signal, env }); } catch (e) { if (!/niet geïnstalleerd/.test(String(e)) || c === s.cmds.at(-1)) throw e; }
    }
    throw new Error(`${lang} is niet geïnstalleerd.`);
  } finally { rmSync(f, { force: true }); }
}
