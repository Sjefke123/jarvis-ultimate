// The page gets only these functions; it never sees Node, files or the master key.
const { contextBridge, ipcRenderer } = require('electron');
contextBridge.exposeInMainWorld('jarvisDesktop', {
  platform: process.platform,
  /** Signs in on this computer without a password. Resolves to {token,name}, or null when there is no owner yet or it is another installation. */
  login: () => ipcRenderer.invoke('desktop:login'),
  /** Local token for /api/local-login; null when JARVIS runs as a separate service. */
  localToken: () => ipcRenderer.invoke('desktop:token'),
  options: () => ipcRenderer.invoke('desktop:options'),
  setOptions: (o) => ipcRenderer.invoke('desktop:set-options', o),
  onListen: (fn) => { const h = () => fn(); ipcRenderer.on('desktop:listen', h); return () => ipcRenderer.off('desktop:listen', h); },
});
