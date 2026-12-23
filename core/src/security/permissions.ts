import type { Db } from '../lib/db.ts';
import type { Bus } from '../lib/bus.ts';
import type { Audit } from './audit.ts';
import { HttpError } from '../lib/http.ts';
import { redact } from '../lib/log.ts';
import { id } from '../lib/util.ts';

export type Effect = 'allow' | 'ask' | 'deny';
export type Risk = 'low' | 'medium' | 'high' | 'critical';
export interface PermissionDef { id: string; nl: string; en: string; risk: Risk; def: Effect; /** Strongest effect a user can store; critical actions always ask. */ max: Effect }

const P = (pid: string, nl: string, en: string, risk: Risk, def: Effect, max: Effect = 'allow'): PermissionDef => ({ id: pid, nl, en, risk, def, max });
export const PERMISSIONS: PermissionDef[] = [
  P('ai.use', 'AI-modellen gebruiken', 'Use AI models', 'low', 'allow'),
  P('memory.read', 'Geheugen lezen', 'Read memory', 'low', 'allow'),
  P('memory.write', 'Dingen onthouden', 'Store memories', 'low', 'allow'),
  P('memory.delete', 'Herinneringen verwijderen', 'Delete memories', 'medium', 'ask'),
  P('fs.read', 'Bestanden lezen in toegestane mappen', 'Read files in allowed folders', 'low', 'allow'),
  P('fs.write', 'Bestanden maken en wijzigen in toegestane mappen', 'Create and change files in allowed folders', 'medium', 'ask'),
  P('fs.delete', 'Bestanden naar de JARVIS-prullenbak verplaatsen', 'Move files to the JARVIS trash', 'high', 'ask', 'ask'),
  P('fs.outside', 'Bestanden buiten de toegestane mappen', 'Files outside the allowed folders', 'high', 'ask', 'ask'),
  P('system.info', 'Systeeminformatie en processen bekijken', 'View system information and processes', 'low', 'allow'),
  P('process.kill', 'Processen stoppen', 'Stop processes', 'high', 'ask'),
  P('app.launch', 'Apps en websites openen', 'Open apps and websites', 'low', 'allow'),
  P('app.close', 'Apps sluiten', 'Close apps', 'medium', 'ask'),
  P('app.install', 'Programma\'s installeren', 'Install programs', 'high', 'ask', 'ask'),
  P('shell.read', 'Leesopdrachten in de terminal', 'Read-only terminal commands', 'low', 'allow'),
  P('shell.exec', 'Terminalopdrachten en scripts uitvoeren', 'Run terminal commands and scripts', 'high', 'ask'),
  P('shell.danger', 'Gevaarlijke terminalopdrachten', 'Dangerous terminal commands', 'critical', 'ask', 'ask'),
  P('system.settings', 'Systeeminstellingen aanpassen', 'Change system settings', 'critical', 'ask', 'ask'),
  P('screen.capture', 'Schermafdruk maken en bekijken', 'Take and view screenshots', 'medium', 'ask'),
  P('window.manage', 'Vensters beheren', 'Manage windows', 'low', 'allow'),
  P('browser.control', 'De browser bedienen', 'Control the browser', 'medium', 'ask'),
  P('net.fetch', 'Openbare webpagina\'s ophalen', 'Fetch public web pages', 'low', 'allow'),
  P('net.local', 'Apparaten in je eigen netwerk benaderen', 'Reach devices in your own network', 'medium', 'ask'),
  P('net.download', 'Bestanden downloaden', 'Download files', 'medium', 'ask'),
  P('phone.control', 'Je telefoon bedienen (zaklamp, wekker, apps, berichten klaarzetten)', 'Control your phone (flashlight, alarm, apps, preparing messages)', 'medium', 'ask'),
  P('phone.private', 'Contacten, agenda en locatie van je telefoon lezen', 'Read contacts, calendar and location on your phone', 'high', 'ask'),
  P('server.read', 'Serverstatus en logs lezen', 'Read server status and logs', 'low', 'allow'),
  P('server.exec', 'Opdrachten op een server uitvoeren', 'Run commands on a server', 'high', 'ask', 'ask'),
  P('server.restart', 'Services en containers (her)starten of stoppen', 'Restart or stop services and containers', 'high', 'ask'),
  P('server.update', 'Server bijwerken of herstarten', 'Update or reboot a server', 'critical', 'ask', 'ask'),
  P('integration.read', 'Koppelingen uitlezen', 'Read integrations', 'low', 'allow'),
  P('integration.write', 'Acties via koppelingen uitvoeren', 'Act through integrations', 'medium', 'ask'),
  P('automation.manage', 'Automatiseringen maken of wijzigen', 'Create or change automations', 'medium', 'ask'),
  P('skill.run', 'Skills gebruiken', 'Use skills', 'low', 'allow'),
  P('skill.install', 'Skills installeren of wijzigen', 'Install or change skills', 'high', 'ask', 'ask'),
  P('project.build', 'Softwareprojecten bouwen en testen', 'Build and test software projects', 'medium', 'ask'),
  P('device.control', 'Een ander gekoppeld apparaat bedienen', 'Control another paired device', 'high', 'ask'),
  P('settings.change', 'Instellingen van JARVIS wijzigen', 'Change JARVIS settings', 'high', 'ask', 'ask'),
  P('notify', 'Meldingen sturen', 'Send notifications', 'low', 'allow'),
];
const DEFS = new Map(PERMISSIONS.map((p) => [p.id, p]));
const RANK: Record<Effect, number> = { deny: 0, ask: 1, allow: 2 };

export interface Actor { type: 'user' | 'agent' | 'skill' | 'automation' | 'system'; id: string }
export interface AccessRequest { actor: Actor; permission: string; title: string; detail?: string; runId?: string; /** Extra scopes that must also allow this, e.g. the skill an agent is running. */ risk?: Risk; signal?: AbortSignal }
export interface Approval { id: string; ts: number; actor: string; permission: string; title: string; detail: string; risk: Risk; status: 'pending' | 'approved' | 'denied' | 'expired'; run_id: string | null }

export class PermissionDenied extends HttpError {
  constructor(msg: string) { super(403, msg, 'permission_denied'); }
}

export class Permissions {
  private db: Db; private bus: Bus; private audit: Audit;
  private waiting = new Map<string, { resolve: (ok: boolean) => void; req: AccessRequest }>();
  private runGrants = new Map<string, Set<string>>();
  /** How long an unanswered question stays open; after that the answer is no. */
  approvalTimeoutMs = 15 * 60_000;

  constructor(db: Db, bus: Bus, audit: Audit) {
    this.db = db; this.bus = bus; this.audit = audit;
    // Questions from before a restart can no longer be honoured.
    db.run("UPDATE approvals SET status='expired' WHERE status='pending'");
  }

  def(pid: string): PermissionDef { const d = DEFS.get(pid); if (!d) throw new Error(`Onbekende permissie: ${pid}`); return d; }

  /** Effective policy for a scope (`*`, `agent:coding`, `skill:weather`, `automation:x`). */
  effect(pid: string, scope: string): Effect {
    const d = this.def(pid);
    const row = (s: string) => this.db.get<{ effect: Effect }>('SELECT effect FROM policies WHERE scope=? AND permission=?', s, pid)?.effect;
    const e = row(scope) ?? row('*') ?? d.def;
    return RANK[e] > RANK[d.max] ? d.max : e;
  }
  policies(): { scope: string; permission: string; effect: Effect }[] { return this.db.all('SELECT scope, permission, effect FROM policies ORDER BY scope, permission'); }

  /** Only reachable from an authenticated user session, never from a tool. */
  setPolicy(scope: string, pid: string, effect: Effect | null): void {
    const d = this.def(pid);
    if (effect === null) this.db.run('DELETE FROM policies WHERE scope=? AND permission=?', scope, pid);
    else {
      if (!(effect in RANK)) throw new HttpError(400, 'Kies allow, ask of deny.');
      if (RANK[effect] > RANK[d.max]) throw new HttpError(400, `"${d.nl}" kan niet permanent worden toegestaan; JARVIS vraagt hier altijd om toestemming.`, 'policy_max');
      this.db.run('INSERT INTO policies(scope,permission,effect,updated_at) VALUES(?,?,?,?) ON CONFLICT(scope,permission) DO UPDATE SET effect=excluded.effect, updated_at=excluded.updated_at', scope, pid, effect, Date.now());
    }
    this.audit.add('user', 'policy.set', `${scope} ${pid}`, effect ?? 'standaard');
    this.bus.emit('policy.changed', { scope, permission: pid, effect });
  }

  grantRun(runId: string, permissions: string[]): void { const s = this.runGrants.get(runId) ?? new Set(); for (const p of permissions) if (this.def(p).max === 'allow') s.add(p); this.runGrants.set(runId, s); }
  endRun(runId: string): void {
    this.runGrants.delete(runId);
    for (const [aid, w] of this.waiting) if (w.req.runId === runId) this.settle(aid, false, 'run beëindigd', 'expired');
  }

  /** Resolves when the action may proceed and throws PermissionDenied otherwise. */
  async require(req: AccessRequest): Promise<void> {
    const d = this.def(req.permission), who = `${req.actor.type}:${req.actor.id}`;
    if (req.actor.type === 'user' || req.actor.type === 'system') { this.audit.add(who, req.permission, req.title, 'toegestaan'); return; }
    const e = this.effect(req.permission, who);
    if (e === 'deny') { this.audit.add(who, req.permission, req.title, 'geweigerd (beleid)'); throw new PermissionDenied(`Niet toegestaan volgens je beveiligingsinstellingen: ${d.nl.toLowerCase()}.`); }
    if (e === 'allow' || (req.runId && this.runGrants.get(req.runId)?.has(req.permission))) {
      if (d.risk !== 'low') this.audit.add(who, req.permission, req.title, 'toegestaan', req.detail);
      return;
    }
    if (!(await this.ask(req, d, who))) throw new PermissionDenied(`Je hebt geen toestemming gegeven voor: ${req.title}`);
  }

  private ask(req: AccessRequest, d: PermissionDef, who: string): Promise<boolean> {
    const a: Approval = { id: id('apr'), ts: Date.now(), actor: who, permission: req.permission, title: redact(req.title).slice(0, 300), detail: redact(req.detail ?? '').slice(0, 6000), risk: req.risk ?? d.risk, status: 'pending', run_id: req.runId ?? null };
    this.db.run('INSERT INTO approvals(id,ts,actor,permission,title,detail,risk,status,run_id) VALUES(?,?,?,?,?,?,?,?,?)', a.id, a.ts, a.actor, a.permission, a.title, a.detail, a.risk, a.status, a.run_id);
    return new Promise<boolean>((resolve) => {
      const timer = setTimeout(() => this.settle(a.id, false, 'geen antwoord', 'expired'), this.approvalTimeoutMs);
      const stop = () => this.settle(a.id, false, 'afgebroken', 'expired');
      req.signal?.addEventListener('abort', stop, { once: true });
      this.waiting.set(a.id, { req, resolve: (ok) => { clearTimeout(timer); req.signal?.removeEventListener('abort', stop); resolve(ok); } });
      this.bus.emit('approval.request', { ...a, canAlways: d.max === 'allow', label: d.nl, labelEn: d.en });
    });
  }

  private settle(aid: string, ok: boolean, by: string, status: Approval['status']): boolean {
    const w = this.waiting.get(aid);
    if (!w) return false;
    this.waiting.delete(aid);
    this.db.run('UPDATE approvals SET status=?, decided_by=?, decided_at=? WHERE id=?', status, by, Date.now(), aid);
    this.audit.add(by, `approval.${status}`, w.req.title, ok ? 'toegestaan' : 'geweigerd', { permission: w.req.permission, actor: w.req.actor });
    this.bus.emit('approval.done', { id: aid, status });
    w.resolve(ok);
    return true;
  }

  /** `scope`: once, run (rest of this task) or always (stored, only where the permission allows it). */
  decide(aid: string, approve: boolean, scope: 'once' | 'run' | 'always', by: string): void {
    const w = this.waiting.get(aid);
    if (!w) throw new HttpError(410, 'Deze vraag is al beantwoord of verlopen.', 'gone');
    const { actor, permission, runId } = w.req;
    if (approve && scope === 'run' && runId) this.grantRun(runId, [permission]);
    if (approve && scope === 'always') this.setPolicy(`${actor.type}:${actor.id}`, permission, 'allow');
    if (!approve && scope === 'always') this.setPolicy(`${actor.type}:${actor.id}`, permission, 'deny');
    this.settle(aid, approve, by, approve ? 'approved' : 'denied');
  }

  pending(): (Approval & { canAlways: boolean; label: string; labelEn: string })[] {
    return this.db.all<Approval>("SELECT * FROM approvals WHERE status='pending' ORDER BY ts").map((a) => { const d = this.def(a.permission); return { ...a, canAlways: d.max === 'allow', label: d.nl, labelEn: d.en }; });
  }
  history(limit = 100): Approval[] { return this.db.all('SELECT * FROM approvals ORDER BY ts DESC LIMIT ?', limit); }
}
