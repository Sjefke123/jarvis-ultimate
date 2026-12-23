import { app, BrowserWindow, dialog, globalShortcut, ipcMain, Menu, nativeImage, session, shell, Tray } from 'electron';
import { mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { CoreProcess, dataDir } from './core.mjs';

const here = dirname(fileURLToPath(import.meta.url)), entry = app.isPackaged ? join(process.resourcesPath, 'core', 'dist', 'jarvis.mjs') : process.env.JARVIS_CORE || join(here, '..', '..', 'dist', 'jarvis.mjs');
if (process.env.JARVIS_DESKTOP_PROFILE) app.setPath('userData', process.env.JARVIS_DESKTOP_PROFILE);
const optFile = () => join(app.getPath('userData'), 'desktop.json'), DEFAULTS = { hotkey: 'Control+Alt+J', autostart: false, tray: true, startHidden: false };
let opts = { ...DEFAULTS }, win = null, tray = null, quitting = false; const core = new CoreProcess(entry);

if (!app.requestSingleInstanceLock()) app.quit(); else {
  app.on('second-instance', () => show()); app.setAppUserModelId('app.jarvis.ultimate');
  app.whenReady().then(boot).catch((e) => { dialog.showErrorBox('JARVIS kan niet starten', String(e?.message ?? e)); app.exit(1); });
}

const icon = (s) => nativeImage.createFromPath(join(here, 'icon.png')).resize({ width: s, height: s });
const own = (u) => { try { return !!core.url && new URL(u).origin === core.url; } catch { return false; } };

async function boot() {
  try { const j = JSON.parse(readFileSync(optFile(), 'utf8')); for (const k of Object.keys(DEFAULTS)) if (typeof j[k] === typeof DEFAULTS[k]) opts[k] = j[k]; } catch { /* first start */ }
  // Microphone only for JARVIS itself; the page asks for the user's consent before it listens.
  const allow = (perm, url, media) => own(url) && (perm === 'media' ? !media?.includes('video') : ['clipboard-sanitized-write', 'notifications', 'fullscreen'].includes(perm));
  session.defaultSession.setPermissionRequestHandler((_wc, perm, cb, d) => cb(allow(perm, d.requestingUrl ?? '', d.mediaTypes)));
  session.defaultSession.setPermissionCheckHandler((_wc, perm, origin, d) => allow(perm, origin, d.mediaType ? [d.mediaType] : []));
  Menu.setApplicationMenu(process.platform === 'darwin' ? undefined : null); makeWindow(); makeTray(); hotkey(opts.hotkey);
  core.on('ready', (url) => { void win?.loadURL(url); }); core.on('down', () => { if (win && !win.isDestroyed()) void win.loadFile(join(here, 'start.html')); });
  core.on('failed', async (text) => { const r = await dialog.showMessageBox({ type: 'error', title: 'JARVIS', message: 'JARVIS blijft stoppen', detail: `${text}\n\nJe gegevens in ${dataDir} zijn niet veranderd.`, buttons: ['Opnieuw proberen', 'Afsluiten'], defaultId: 0, cancelId: 1 }); if (r.response === 0) core.retry(); else quit(); });
  await core.start();
}
function makeWindow() {
  win = new BrowserWindow({ width: 1280, height: 840, minWidth: 380, minHeight: 560, backgroundColor: '#000000', show: false, title: 'JARVIS', icon: icon(256), autoHideMenuBar: true, webPreferences: { preload: join(here, 'preload.cjs'), contextIsolation: true, sandbox: true, nodeIntegration: false, webviewTag: false, spellcheck: false, backgroundThrottling: false } });
  win.once('ready-to-show', () => { if (!(opts.startHidden || process.argv.includes('--hidden')) || !tray) win.show(); });
  win.on('close', (e) => { if (!quitting && opts.tray && tray) { e.preventDefault(); win.hide(); } }); win.on('closed', () => { win = null; });
  const wc = win.webContents, outside = (u) => { if (/^https?:\/\//.test(u)) void shell.openExternal(u); };
  wc.on('will-navigate', (e) => { if (!own(e.url)) { e.preventDefault(); outside(e.url); } }); wc.on('will-redirect', (e) => { if (!own(e.url)) e.preventDefault(); }); wc.on('will-attach-webview', (e) => e.preventDefault());
  wc.setWindowOpenHandler(({ url }) => { outside(url); return { action: 'deny' }; });
  wc.on('render-process-gone', () => { if (core.url && win) void win.loadURL(core.url); });
  void (core.url ? win.loadURL(core.url) : win.loadFile(join(here, 'start.html')));
}
function show() { if (!win) makeWindow(); if (win.isMinimized()) win.restore(); win.show(); win.focus(); }
function makeTray() {
  try { tray = new Tray(icon(process.platform === 'win32' ? 16 : 22)); } catch { tray = null; return; }
  tray.setToolTip('JARVIS'); tray.on('click', () => (win?.isVisible() && win.isFocused() ? win.hide() : show())); menu();
}
function menu() { tray?.setContextMenu(Menu.buildFromTemplate([{ label: 'Openen', click: show }, { label: 'Praten met JARVIS', accelerator: opts.hotkey || undefined, click: listen }, { type: 'separator' }, { label: 'Meestarten met de computer', type: 'checkbox', checked: opts.autostart, click: (i) => apply({ autostart: i.checked }) }, { label: 'Gegevensmap openen', click: () => void shell.openPath(dataDir) }, { type: 'separator' }, { label: 'Afsluiten', click: quit }])); }
function listen() { show(); win?.webContents.send('desktop:listen'); }
function hotkey(k) { globalShortcut.unregisterAll(); if (!k) return true; try { return globalShortcut.register(k, listen); } catch { return false; } }
function apply(o) {
  const next = { ...opts }; for (const k of Object.keys(DEFAULTS)) if (typeof o?.[k] === typeof DEFAULTS[k]) next[k] = o[k];
  if (next.hotkey.length > 60) next.hotkey = opts.hotkey; let warning; if (next.hotkey !== opts.hotkey && !hotkey(next.hotkey)) { warning = 'Deze sneltoets is al in gebruik of ongeldig.'; next.hotkey = opts.hotkey; hotkey(opts.hotkey); }
  if (next.autostart !== opts.autostart) autostart(next.autostart); opts = next; mkdirSync(app.getPath('userData'), { recursive: true }); writeFileSync(optFile(), JSON.stringify(opts, null, 2)); menu(); return { ...opts, warning };
}
function autostart(on) {
  if (process.platform !== 'linux') { app.setLoginItemSettings({ openAtLogin: on, args: ['--hidden'] }); return; }
  const f = join(app.getPath('appData'), 'autostart', 'jarvis.desktop'), bin = process.env.APPIMAGE || process.execPath; mkdirSync(dirname(f), { recursive: true });
  writeFileSync(f, `[Desktop Entry]\nType=Application\nName=JARVIS\nExec="${bin.replace(/(["`$\\])/g, '\\$1')}" --hidden\nHidden=${!on}\nX-GNOME-Autostart-enabled=${on}\n`);
}
const guard = (fn) => (e, ...a) => { if (!own(e.senderFrame?.url ?? '') || e.senderFrame !== e.sender.mainFrame) throw new Error('Niet toegestaan.'); return fn(...a); };
ipcMain.handle('desktop:login', guard(() => core.login())); ipcMain.handle('desktop:token', guard(() => (core.own ? core.token : null))); ipcMain.handle('desktop:options', guard(() => ({ ...opts, own: core.own, version: app.getVersion() }))); ipcMain.handle('desktop:set-options', guard(apply));
function quit() { quitting = true; app.quit(); }
app.on('window-all-closed', () => { if (!tray || !opts.tray) quit(); }); let stopped = false;
app.on('before-quit', (e) => { quitting = true; if (stopped) return; e.preventDefault(); globalShortcut.unregisterAll(); void core.stop().finally(() => { stopped = true; app.quit(); }); });
