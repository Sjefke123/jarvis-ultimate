import { HttpError } from '../lib/http.ts';
import type { Effect, Permissions } from './permissions.ts';

/** The control choices of the setup: plain groups over the detailed permissions, shared by desktop, web and phone. */
export type Level = 'off' | 'ask' | 'on';
export interface Area { id: string; icon: string; nl: string; en: string; nlInfo: string; enInfo: string; permissions: string[] }
const A = (id: string, icon: string, nl: string, en: string, nlInfo: string, enInfo: string, permissions: string[]): Area => ({ id, icon, nl, en, nlInfo, enInfo, permissions });
export const AREAS: Area[] = [
  A('apps', 'app', 'Apps, websites en vensters', 'Apps, websites and windows', 'Openen, sluiten en verplaatsen', 'Open, close and move them', ['app.launch', 'app.close', 'window.manage', 'process.kill']),
  A('files', 'file', 'Bestanden', 'Files', 'Lezen en maken in de toegestane mappen', 'Read and create in the allowed folders', ['fs.read', 'fs.write', 'fs.delete', 'fs.outside']),
  A('terminal', 'terminal', 'Opdrachten in de terminal', 'Terminal commands', 'Opdrachten en scripts uitvoeren', 'Run commands and scripts', ['shell.read', 'shell.exec', 'shell.danger']),
  A('system', 'settings', 'Systeeminstellingen en programma\'s', 'System settings and programs', 'Instellingen wijzigen en programma\'s installeren', 'Change settings and install programs', ['system.settings', 'app.install']),
  A('screen', 'monitor', 'Scherm en browser', 'Screen and browser', 'Meekijken en de browser bedienen', 'Look at the screen and control the browser', ['screen.capture', 'browser.control']),
  A('web', 'globe', 'Internet en eigen netwerk', 'Internet and own network', 'Downloaden en apparaten in huis benaderen', 'Download and reach devices at home', ['net.fetch', 'net.download', 'net.local']),
  A('servers', 'server', 'Servers en koppelingen', 'Servers and integrations', 'Servers beheren en acties via koppelingen', 'Manage servers and act through integrations', ['server.read', 'server.exec', 'server.restart', 'server.update', 'integration.read', 'integration.write']),
  A('phone', 'phone', 'Je telefoon en andere apparaten', 'Your phone and other devices', 'Bedienen, contacten, agenda en locatie', 'Control, contacts, calendar and location', ['phone.control', 'phone.private', 'device.control']),
];
const RANK: Record<Effect, number> = { deny: 0, ask: 1, allow: 2 };

export class Areas {
  private perms: Permissions;
  constructor(perms: Permissions) { this.perms = perms; }
  /** What a choice means for one permission. Looking at harmless things needs no question; dangerous actions keep asking even at "on". */
  private want(pid: string, l: Level): Effect { const d = this.perms.def(pid); return l === 'off' ? 'deny' : l === 'ask' ? (d.risk === 'low' ? 'allow' : 'ask') : d.max; }
  level(a: Area): Level {
    const now = a.permissions.map((p) => this.perms.effect(p, '*'));
    if (now.every((e) => e === 'deny')) return 'off';
    return a.permissions.every((p, i) => RANK[now[i]] >= RANK[this.want(p, 'on')]) && a.permissions.some((p) => this.want(p, 'on') !== this.want(p, 'ask')) ? 'on' : 'ask';
  }
  list(): (Omit<Area, 'permissions'> & { level: Level; canOn: boolean })[] { return AREAS.map(({ permissions, ...a }) => ({ ...a, level: this.level({ ...a, permissions }), canOn: permissions.some((p) => this.want(p, 'on') !== this.want(p, 'ask')) })); }
  /** Only reachable from a signed-in person, never from a tool. */
  set(id: string, l: unknown): void {
    if (l !== 'off' && l !== 'ask' && l !== 'on') throw new HttpError(400, 'Kies off, ask of on.');
    const l2 = id === '*' ? AREAS : AREAS.filter((a) => a.id === id); if (!l2.length) throw new HttpError(404, 'Dit onderdeel bestaat niet.');
    for (const a of l2) for (const p of a.permissions) this.perms.setPolicy('*', p, this.want(p, l));
  }
}
