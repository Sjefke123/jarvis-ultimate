import os from 'node:os';
import { execFile } from 'node:child_process';
import { existsSync, readdirSync, readFileSync, statfsSync } from 'node:fs';
import { round } from '../lib/util.ts';

export interface Gpu { name: string; vramMb: number; kind: 'nvidia' | 'amd' | 'intel' | 'apple' | 'other' }
export interface Battery { present: boolean; level: number; charging: boolean }
export interface Hardware {
  platform: NodeJS.Platform; arch: string; os: string; hostname: string; cpu: string; threads: number; cores: number;
  ramMb: number; freeRamMb: number; gpus: Gpu[]; vramMb: number; unified: boolean; battery: Battery; diskFreeMb: number; tier: 'mini' | 'klein' | 'middel' | 'groot' | 'werkstation';
}

export function run(cmd: string, args: string[], timeout = 6000): Promise<string> {
  return new Promise((resolve) => execFile(cmd, args, { timeout, windowsHide: true, maxBuffer: 8 << 20, env: { ...process.env, LC_ALL: 'C' } }, (e, out) => resolve(e ? '' : String(out))));
}
export const powershell = (script: string, timeout = 12_000): Promise<string> => run('powershell.exe', ['-NoProfile', '-NonInteractive', '-ExecutionPolicy', 'Bypass', '-Command', `[Console]::OutputEncoding=[Text.Encoding]::UTF8; ${script}`], timeout);

const read = (p: string): string => { try { return readFileSync(p, 'utf8').trim(); } catch { return ''; } };

function physicalCores(threads: number): number {
  if (process.platform === 'linux') {
    const ids = new Set<string>();
    let phys = '';
    for (const l of read('/proc/cpuinfo').split('\n')) { if (l.startsWith('physical id')) phys = l; if (l.startsWith('core id')) ids.add(phys + l); }
    if (ids.size) return ids.size;
    return threads;
  }
  return process.arch === 'arm64' ? threads : Math.max(1, Math.round(threads / 2));
}

/** Memory that is really available: Linux reports reclaimable cache separately. */
export function freeRamMb(): number {
  const m = process.platform === 'linux' ? /MemAvailable:\s+(\d+)/.exec(read('/proc/meminfo')) : null;
  return Math.round(m ? +m[1] / 1024 : os.freemem() / 1048576);
}

async function gpus(): Promise<Gpu[]> {
  const out: Gpu[] = [];
  const nv = await run('nvidia-smi', ['--query-gpu=name,memory.total', '--format=csv,noheader,nounits']);
  for (const l of nv.split('\n').filter(Boolean)) { const [n, m] = l.split(',').map((x) => x.trim()); if (m) out.push({ name: n, vramMb: +m || 0, kind: 'nvidia' }); }
  if (process.platform === 'linux') {
    const base = '/sys/class/drm';
    for (const c of existsSync(base) ? readdirSync(base).filter((x) => /^card\d+$/.test(x)) : []) {
      const v = read(`${base}/${c}/device/vendor`), vram = +read(`${base}/${c}/device/mem_info_vram_total`) / 1048576 || 0;
      if (v === '0x1002') out.push({ name: `AMD ${read(`${base}/${c}/device/product_name`) || 'Radeon'}`.trim(), vramMb: Math.round(vram), kind: 'amd' });
      else if (v === '0x8086') out.push({ name: 'Intel Graphics', vramMb: 0, kind: 'intel' });
    }
  } else if (process.platform === 'win32') {
    const j = await powershell(`$r=Get-ItemProperty 'HKLM:\\SYSTEM\\ControlSet001\\Control\\Class\\{4d36e968-e325-11ce-bfc1-08002be10318}\\0*' -ErrorAction SilentlyContinue | Select-Object DriverDesc,'HardwareInformation.qwMemorySize'; $r | ConvertTo-Json -Compress`);
    try {
      for (const g of [JSON.parse(j)].flat()) {
        const n = String(g.DriverDesc ?? ''), vram = Math.round((+g['HardwareInformation.qwMemorySize'] || 0) / 1048576);
        if (!n || out.some((o) => o.name.includes(n) || n.includes(o.name))) continue;
        out.push({ name: n, vramMb: /intel(?!.*arc)/i.test(n) ? 0 : vram, kind: /nvidia/i.test(n) ? 'nvidia' : /amd|radeon/i.test(n) ? 'amd' : /intel/i.test(n) ? 'intel' : 'other' });
      }
    } catch { /* no display adapter information */ }
  } else if (process.platform === 'darwin' && process.arch === 'arm64') out.push({ name: os.cpus()[0]?.model ?? 'Apple', vramMb: Math.round(os.totalmem() / 1048576 * 0.7), kind: 'apple' });
  return out;
}

export async function battery(): Promise<Battery> {
  if (process.platform === 'linux') {
    const base = '/sys/class/power_supply';
    for (const b of existsSync(base) ? readdirSync(base).filter((x) => /^BAT/i.test(x)) : []) return { present: true, level: +read(`${base}/${b}/capacity`) || 0, charging: !/discharging/i.test(read(`${base}/${b}/status`)) };
  } else if (process.platform === 'win32') {
    const [lvl, st] = (await powershell('$b=Get-CimInstance Win32_Battery | Select-Object -First 1; if($b){"$($b.EstimatedChargeRemaining) $($b.BatteryStatus)"}')).trim().split(' ');
    if (lvl) return { present: true, level: +lvl, charging: st !== '1' };
  } else if (process.platform === 'darwin') {
    const m = /(\d+)%;\s*(\w+)/.exec(await run('pmset', ['-g', 'batt']));
    if (m) return { present: true, level: +m[1], charging: m[2] !== 'discharging' };
  }
  return { present: false, level: 100, charging: true };
}

let cached: { at: number; hw: Hardware } | null = null;
export async function detectHardware(dataDir = '.', fresh = false): Promise<Hardware> {
  if (cached && !fresh && Date.now() - cached.at < 300_000) return { ...cached.hw, freeRamMb: freeRamMb() };
  const cpus = os.cpus(), threads = cpus.length || os.availableParallelism(), [g, bat] = await Promise.all([gpus(), battery()]);
  const ramMb = Math.round(os.totalmem() / 1048576), unified = g.some((x) => x.kind === 'apple'), vramMb = Math.max(0, ...g.map((x) => x.vramMb));
  let diskFreeMb = 0;
  try { const s = statfsSync(dataDir); diskFreeMb = Math.round((s.bavail * s.bsize) / 1048576); } catch { /* folder does not exist yet */ }
  const usable = unified ? ramMb * 0.7 : Math.max(vramMb, ramMb * 0.6);
  const tier = usable < 2600 ? 'mini' : usable < 6500 ? 'klein' : usable < 14_000 ? 'middel' : usable < 40_000 ? 'groot' : 'werkstation';
  const pretty = process.platform === 'linux' ? (/PRETTY_NAME="?([^"\n]+)/.exec(read('/etc/os-release'))?.[1] ?? 'Linux') : `${os.type()} ${os.release()}`;
  const hw: Hardware = { platform: process.platform, arch: process.arch, os: pretty, hostname: os.hostname(), cpu: (cpus[0]?.model ?? 'onbekend').replace(/\s+/g, ' ').trim(), threads, cores: physicalCores(threads), ramMb, freeRamMb: freeRamMb(), gpus: g, vramMb, unified, battery: bat, diskFreeMb, tier };
  cached = { at: Date.now(), hw };
  return hw;
}

export interface Fit { ok: boolean; where: 'gpu' | 'cpu' | 'mix' | 'none'; needMb: number; note: string }
/** Can this model run here? Leaves room for the rest of the system. */
export function fits(sizeMb: number, hw: Hardware, ctx = 8192): Fit {
  const needMb = Math.round(sizeMb * 1.08 + 250 + ctx / 24);
  if (hw.vramMb && needMb < hw.vramMb * 0.92) return { ok: true, where: 'gpu', needMb, note: `past helemaal in de videokaart (${round(needMb / 1024)} GB)` };
  if (needMb < hw.ramMb * 0.62) return { ok: true, where: hw.vramMb > 2000 ? 'mix' : 'cpu', needMb, note: `draait op de processor (${round(needMb / 1024)} GB werkgeheugen)` };
  return { ok: false, where: 'none', needMb, note: `heeft ongeveer ${round(needMb / 1024)} GB nodig; te groot voor deze computer` };
}
