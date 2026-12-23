import { checkArgs } from '../tools/args.ts';
import { judge, mockBroker } from './mocks.ts';
import { PHONE_PERMISSIONS } from './prompts.ts';
import { scanSkill } from './scan.ts';
import { checkManifest, type Bundle } from './types.ts';

// QuickJS has no URL class; the checks only need the host name.
(globalThis as any).URL ??= class { hostname: string; protocol: string; constructor(u: string) { const m = /^(https?:)\/\/(?:[^/?#@]*@)?(\[[^\]]+\]|[^/:?#]+)/i.exec(u); if (!m) throw new Error('Ongeldig webadres: ' + u); this.protocol = m[1].toLowerCase(); this.hostname = m[2].toLowerCase(); } };

/** The checks of the computer, bundled for the Android app. Runs in its own engine, apart from the skill. */
(globalThis as any).T = {
  check: (b: Bundle) => { const problems = checkManifest(b.manifest); if (problems.length) return { problems, scan: null }; const no = b.manifest.permissions.filter((p) => !PHONE_PERMISSIONS.includes(p)); return { problems: [], computer: no, scan: scanSkill(b.manifest, b.code, b.docs ?? '') }; },
  args: (b: Bundle, action: string, raw: unknown) => { const a = b.manifest.actions[action]; return a ? checkArgs(a.params, a.required, raw) : { args: {}, problems: [`De actie “${action}” bestaat niet.`] }; },
  mock: mockBroker, judge,
};
