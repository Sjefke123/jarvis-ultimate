import { spawn, type ChildProcess } from 'node:child_process';
import { existsSync, mkdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import os from 'node:os';
import { join } from 'node:path';
import { WebSocket } from 'ws';
import { HttpError } from '../lib/http.ts';
import { id, sleep, truncate } from '../lib/util.ts';
import { hostIsPrivate } from '../security/netguard.ts';
import { cleanEnv, WIN, MAC } from './computer.ts';

const SPOTS = WIN
  ? ['ProgramFiles', 'ProgramFiles(x86)', 'LOCALAPPDATA'].flatMap((v) => (process.env[v] ? ['Google\\Chrome\\Application\\chrome.exe', 'Microsoft\\Edge\\Application\\msedge.exe', 'BraveSoftware\\Brave-Browser\\Application\\brave.exe', 'Chromium\\Application\\chrome.exe'].map((p) => join(process.env[v]!, p)) : []))
  : MAC ? ['/Applications/Google Chrome.app/Contents/MacOS/Google Chrome', '/Applications/Microsoft Edge.app/Contents/MacOS/Microsoft Edge', '/Applications/Brave Browser.app/Contents/MacOS/Brave Browser']
    : ['/usr/bin/google-chrome', '/usr/bin/google-chrome-stable', '/usr/bin/chromium', '/usr/bin/chromium-browser', '/usr/bin/microsoft-edge', '/usr/bin/brave-browser', '/snap/bin/chromium', '/opt/pw-browsers/chromium'];
export const browserPath = (): string | null => [process.env.JARVIS_BROWSER, ...SPOTS].find((p) => p && existsSync(p)) ?? null;

/** Collects what a person can see and use on the page, with a number for every link, button and field. */
const SNAPSHOT = `(() => {
  const vis = (e) => { const r = e.getBoundingClientRect(), s = getComputedStyle(e); return r.width > 1 && r.height > 1 && s.visibility !== 'hidden' && s.display !== 'none' && +s.opacity > 0.05; };
  const name = (e) => (e.getAttribute('aria-label') || (e.labels && e.labels[0] && e.labels[0].innerText) || e.placeholder || e.innerText || e.title || e.alt || e.name || '').replace(/\\s+/g, ' ').trim().slice(0, 90);
  document.querySelectorAll('[data-jarvis]').forEach((e) => e.removeAttribute('data-jarvis'));
  let n = 0; const items = [];
  for (const e of document.querySelectorAll('a[href],button,input,textarea,select,[role=button],[role=link],[role=tab],[role=menuitem],[role=checkbox],[contenteditable=true],summary')) {
    if (!vis(e) || e.disabled || n >= 120) continue; const t = name(e); if (!t && !/^(INPUT|TEXTAREA|SELECT)$/.test(e.tagName)) continue;
    e.setAttribute('data-jarvis', String(++n));
    items.push({ ref: n, soort: e.tagName === 'A' ? 'link' : e.tagName === 'INPUT' ? 'veld:' + e.type : e.tagName.toLowerCase(), tekst: t, waarde: /^(INPUT|TEXTAREA|SELECT)$/.test(e.tagName) && e.type !== 'password' ? String(e.value).slice(0, 60) : undefined });
  }
  return { url: location.href, titel: document.title, tekst: (document.querySelector('main,article') || document.body).innerText.replace(/\\n{3,}/g, '\\n\\n').slice(0, 7000), onderdelen: items };
})()`;

/** Controls an own browser window through the official DevTools protocol, with a separate profile. */
export class Browser {
  private dir: string; private proc: ChildProcess | null = null; private ws: WebSocket | null = null; private seq = 0; private session = ''; private headless: () => boolean;
  private waiting = new Map<number, { ok: (v: any) => void; fail: (e: Error) => void }>(); private last = Date.now(); private timer: NodeJS.Timeout | null = null; private loads: (() => void)[] = [];
  constructor(dataDir: string, headless: () => boolean = () => !WIN && !MAC && !process.env.DISPLAY && !process.env.WAYLAND_DISPLAY) { this.dir = join(dataDir, 'browser'); this.headless = headless; }
  get running(): boolean { return this.ws?.readyState === WebSocket.OPEN; }

  private async start(): Promise<void> {
    this.last = Date.now(); if (this.running) return;
    const bin = browserPath(); if (!bin) throw new HttpError(501, 'Geen Chrome, Edge, Brave of Chromium gevonden op deze computer.');
    mkdirSync(this.dir, { recursive: true }); const portFile = join(this.dir, 'DevToolsActivePort'); rmSync(portFile, { force: true });
    const args = ['--remote-debugging-port=0', `--user-data-dir=${this.dir}`, '--no-first-run', '--no-default-browser-check', '--disable-sync', '--window-size=1280,900', ...(this.headless() ? ['--headless=new'] : []), ...(!WIN && process.getuid?.() === 0 ? ['--no-sandbox'] : []), 'about:blank'];
    const proc = spawn(bin, args, { stdio: 'ignore', env: cleanEnv(), detached: false }); this.proc = proc; proc.once('exit', () => { if (this.proc === proc) { this.ws?.close(); this.ws = null; this.proc = null; } });
    for (let i = 0; i < 100 && !existsSync(portFile); i++) { if (proc.exitCode !== null) throw new Error('De browser sloot meteen weer af.'); await sleep(150); }
    const [port, path] = readFileSync(portFile, 'utf8').trim().split('\n');
    const ws = new WebSocket(`ws://127.0.0.1:${port}${path}`, { perMessageDeflate: false, maxPayload: 100 << 20 });
    await new Promise<void>((ok, fail) => { ws.once('open', () => ok()); ws.once('error', fail); });
    ws.on('message', (d) => { const m = JSON.parse(d.toString()); if (m.id) { const w = this.waiting.get(m.id); this.waiting.delete(m.id); if (m.error) w?.fail(new Error(m.error.message)); else w?.ok(m.result); } else if (m.method === 'Page.loadEventFired') { for (const f of this.loads.splice(0)) f(); } else if (m.method === 'Target.detachedFromTarget' && m.params.sessionId === this.session) this.session = ''; });
    ws.on('close', () => { for (const w of this.waiting.values()) w.fail(new Error('De browser is gesloten.')); this.waiting.clear(); this.session = ''; });
    ws.on('error', () => undefined);
    this.ws = ws; this.timer ??= setInterval(() => { if (this.running && Date.now() - this.last > 900_000) void this.close(); }, 60_000); this.timer.unref();
  }
  private cmd(method: string, params: any = {}, top = false): Promise<any> {
    return new Promise((ok, fail) => { const n = ++this.seq; const t = setTimeout(() => { this.waiting.delete(n); fail(new Error('De browser reageert niet.')); }, 30_000); this.waiting.set(n, { ok: (v) => { clearTimeout(t); ok(v); }, fail: (e) => { clearTimeout(t); fail(e); } }); this.ws!.send(JSON.stringify({ id: n, method, params, ...(top ? {} : { sessionId: this.session }) })); });
  }
  private async page(): Promise<void> {
    await this.start(); if (this.session) return;
    const { targetInfos } = await this.cmd('Target.getTargets', {}, true); let t = targetInfos.find((x: any) => x.type === 'page' && !x.url.startsWith('devtools:'))?.targetId;
    t ??= (await this.cmd('Target.createTarget', { url: 'about:blank' }, true)).targetId;
    this.session = (await this.cmd('Target.attachToTarget', { targetId: t, flatten: true }, true)).sessionId;
    await this.cmd('Page.enable'); await this.cmd('Runtime.enable');
  }
  private async js(expression: string): Promise<any> { const r = await this.cmd('Runtime.evaluate', { expression, returnByValue: true, awaitPromise: true, userGesture: true }); if (r.exceptionDetails) throw new Error(r.exceptionDetails.exception?.description?.split('\n')[0] ?? 'Fout op de pagina'); return r.result.value; }
  private settle(ms = 12_000): Promise<void> { return Promise.race([new Promise<void>((r) => { this.loads.push(r); }), sleep(ms)]); }

  async open(url: string, allowPrivate = false): Promise<any> {
    const u = new URL(/^[a-z]+:/i.test(url) ? url : `https://${url}`);
    if (!/^https?:$/.test(u.protocol)) throw new HttpError(400, 'Alleen http(s)-pagina\'s.');
    if (!allowPrivate && await hostIsPrivate(u.hostname)) throw new HttpError(403, `${u.hostname} ligt in je eigen netwerk; daarvoor is aparte toestemming nodig.`);
    await this.page(); const w = this.settle(20_000), r = await this.cmd('Page.navigate', { url: u.href }); if (r.errorText) throw new HttpError(502, `Pagina opent niet: ${r.errorText}`);
    await w; await sleep(300); return this.snapshot();
  }
  async snapshot(): Promise<any> { await this.page(); const s = await this.js(SNAPSHOT); return { ...s, tekst: truncate(s.tekst, 6000) }; }
  async click(ref: number): Promise<any> {
    await this.page(); const p = await this.js(`(() => { const e = document.querySelector('[data-jarvis="${+ref}"]'); if (!e) return null; e.scrollIntoView({ block: 'center' }); const r = e.getBoundingClientRect(); return { x: r.x + r.width / 2, y: r.y + r.height / 2 }; })()`);
    if (!p) throw new HttpError(404, `Onderdeel ${ref} bestaat niet meer. Bekijk de pagina opnieuw.`);
    const w = this.settle(2500); for (const type of ['mousePressed', 'mouseReleased']) await this.cmd('Input.dispatchMouseEvent', { type, ...p, button: 'left', clickCount: 1 });
    await w; await sleep(250); return this.snapshot();
  }
  async type(ref: number, text: string, submit = false): Promise<any> {
    await this.page(); const kind = await this.js(`(() => { const e = document.querySelector('[data-jarvis="${+ref}"]'); if (!e) return null; if (e.type === 'password' || /cc-|card|cvc|cvv|iban/i.test((e.autocomplete || '') + (e.name || '') + (e.id || ''))) return 'geheim'; e.focus(); if (e.tagName === 'SELECT') { const o = [...e.options].find((x) => x.text.trim().toLowerCase() === ${JSON.stringify(text.toLowerCase())} || x.value === ${JSON.stringify(text)}); if (!o) return 'optie'; e.value = o.value; e.dispatchEvent(new Event('change', { bubbles: true })); return 'klaar'; } if ('value' in e) e.select?.(); else getSelection().selectAllChildren(e); return 'ok'; })()`);
    if (!kind) throw new HttpError(404, `Onderdeel ${ref} bestaat niet meer. Bekijk de pagina opnieuw.`);
    if (kind === 'geheim') throw new HttpError(403, 'Wachtwoorden en betaalgegevens vul je zelf in. JARVIS typt die nooit.', 'secret_field');
    if (kind === 'optie') throw new HttpError(404, 'Die keuze staat niet in de lijst.');
    if (kind === 'ok') { await this.cmd('Input.dispatchKeyEvent', { type: 'keyDown', key: 'Delete', code: 'Delete', windowsVirtualKeyCode: 46 }); await this.cmd('Input.dispatchKeyEvent', { type: 'keyUp', key: 'Delete', code: 'Delete', windowsVirtualKeyCode: 46 }); await this.cmd('Input.insertText', { text }); }
    if (submit) { const w = this.settle(4000); for (const type of ['keyDown', 'keyUp']) await this.cmd('Input.dispatchKeyEvent', { type, key: 'Enter', code: 'Enter', windowsVirtualKeyCode: 13, text: type === 'keyDown' ? '\r' : undefined }); await w; await sleep(300); }
    return this.snapshot();
  }
  async scroll(dir: 'omlaag' | 'omhoog'): Promise<any> { await this.page(); await this.js(`window.scrollBy(0, ${dir === 'omlaag' ? 1 : -1} * innerHeight * 0.85)`); await sleep(250); return this.snapshot(); }
  async back(): Promise<any> { await this.page(); const w = this.settle(4000); await this.js('history.back()'); await w; return this.snapshot(); }
  async shot(dir: string): Promise<{ path: string }> { await this.page(); mkdirSync(dir, { recursive: true }); const { data } = await this.cmd('Page.captureScreenshot', { format: 'png' }), path = join(dir, `${id('web', 8)}.png`); writeFileSync(path, Buffer.from(data, 'base64')); return { path }; }
  async close(): Promise<void> { if (this.running) await this.cmd('Browser.close', {}, true).catch(() => undefined); this.ws?.close(); this.ws = null; const p = this.proc; this.proc = null; if (p && p.exitCode === null) { await Promise.race([new Promise((r) => { p.once('exit', r); }), sleep(3000)]); if (p.exitCode === null) p.kill('SIGKILL'); } }
}
export { os };
