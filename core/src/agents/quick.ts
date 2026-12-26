import type { Core } from '../core.ts';
import type { ToolCtx, ToolResult } from '../tools/registry.ts';
import { calculate } from '../lib/calc.ts';
import { describeWhen, parseWhen } from '../automation/when.ts';
import { matchApp, apps } from '../tools/computer.ts';
import { errMsg } from '../lib/util.ts';

export interface QuickResult { text: string; ok: boolean; via: string; steps: { tool: string; args: string; ok: boolean }[]; data?: unknown }
const LEAD = /^\s*(?:(?:hey|hé|hee|hi|hallo|ok[eé]?|okay)[\s,]+)?jarvis[\s,!.:]*|^\s*(?:kun je|kan je|kunt u|wil je|zou je|could you|can you|please)\s+|\s+(?:alsjeblieft|alstublieft|aub|a\.u\.b\.|please|even)\s*(?=[.?!]*$)/gi;
export const clean = (t: string): string => { let p = '', x = t.trim(); while (p !== x) { p = x; x = x.replace(LEAD, '').trim(); } return x.replace(/[.?!]+$/, '').trim(); };

/** A short general question that needs no tools: one call to the model answers it, far quicker than an agent. */
export function plain(raw: string): boolean {
  const t = clean(raw).toLowerCase();
  return t.length > 0 && t.length <= 140 && /^(wat|wie|waar|waarom|wanneer|hoe|hoeveel|welke?|what|who|where|why|when|how|which)\b/.test(t)
    && !/\b(mijn|my|ik|computer|pc|laptop|server|bestand(en)?|file|map|folder|skill|project|container|agenda|mail|weer|weather|nieuws|news|vandaag|today|morgen|tomorrow|nu|now|koers|prijs|price|zoek|search|open|maak|make)\b/.test(t);
}

/** Simple commands that need no AI at all: instant, offline and always the same. Returns null when a model should answer. */
export async function quick(k: Core, raw: string, ctx: ToolCtx): Promise<QuickResult | null> {
  const t = clean(raw), en = k.settings.all.general.language === 'en', say = (text: string, via: string, ok = true): QuickResult => ({ text, ok, via, steps: [] }); if (!t || t.length > 300 || /\n/.test(t)) return null;
  const tool = async (name: string, args: any, fmt?: (r: ToolResult) => string): Promise<QuickResult> => { const id = `q_${name}`, title = k.tools.get(name)?.say?.(args) ?? k.tools.get(name)?.nl ?? name; ctx.emit('tool.start', { id, name, title, args: JSON.stringify(args) }); const r = await k.tools.call(name, args, ctx); ctx.emit('tool.end', { id, name, title, ok: r.ok, ms: r.ms, output: r.output.slice(0, 1500) }); return { text: r.ok ? (fmt?.(r) ?? r.output) : r.error ?? r.output, ok: r.ok, via: name, steps: [{ tool: name, args: JSON.stringify(args), ok: r.ok }], data: r.data }; };
  let m: RegExpExecArray | null;
  if (/^(hoe laat is het|wat is de tijd|tijd|what time is it|what's the time)$/i.test(t)) return say(new Date().toLocaleTimeString(en ? 'en-GB' : 'nl-NL', { hour: '2-digit', minute: '2-digit' }).replace(/^/, en ? "It's " : 'Het is ') + '.', 'tijd');
  if (/^(welke dag is het( vandaag)?|wat is de datum( van vandaag)?|datum|what('s| is) the date( today)?|what day is it)$/i.test(t)) return say(`${en ? "It's" : 'Het is'} ${new Date().toLocaleDateString(en ? 'en-GB' : 'nl-NL', { dateStyle: 'full' })}.`, 'datum');
  if (/^(stop|zwijg|stil|hou op|genoeg|cancel|annuleer|shut up)$/i.test(t)) { let n = 0; for (const a of k.runner.active.values()) { a.stop(); n++; } k.bus.emit('voice.stop', {}); return say(n ? (en ? 'Stopped.' : 'Gestopt.') : 'Oké.', 'stop'); }
  const mem = k.memory.parseCommand(t);
  if (mem?.op === 'save') { const w = /^(?:onthoud|remember)/i.test(t) ? null : parseWhen(mem.m.text); if (!w) { try { const r = k.memory.add(mem.m); return say(r.action === 'vervangen' ? `Aangepast: ${mem.m.text}` : `Onthouden: ${mem.m.text}`, 'geheugen'); } catch (e) { return say(errMsg(e), 'geheugen', false); } } }
  if (mem?.op === 'forget') { const hit = (await k.memory.search(mem.q, { limit: 1, strict: true }))[0]; if (!hit) return say(`Ik weet niets over “${mem.q}”.`, 'geheugen'); k.memory.remove(hit.id); return say(`Vergeten: ${hit.text} (terug te halen bij Geheugen).`, 'geheugen'); }
  if ((m = /^(?:wat (?:weet|onthoud) je (?:allemaal )?(?:over|van)|what do you know about)\s+(.+)$/i.exec(t))) { const q = /^(mij|me)$/i.test(m[1]) ? null : m[1], l = q ? await k.memory.search(q, { limit: 10, strict: true }) : k.memory.list({ limit: 15 }); return say(l.length ? l.map((x) => `- ${x.text}`).join('\n') : 'Daar heb ik nog niets over onthouden.', 'geheugen'); }
  if ((m = /^(?:zet |maak |start |stel )?(?:een |a |set a |set )?(?:timer|kookwekker)\s*(?:van|voor|op|for|of|in)?\s*(.+?)(?:\s+in)?$/i.exec(t)) || (m = /^(?:set|start) an? (.+?) timer$/i.exec(t))) { const w = parseWhen(`over ${m[1]}`); if (w?.when.type === 'at') { await k.tools.call('reminder', { text: en ? 'Timer finished' : 'De timer is klaar', when: `over ${m[1]}` }, ctx); return say(`${en ? 'Timer set for' : 'Timer gezet voor'} ${m[1]}.`, 'timer'); } }
  if ((m = /^(?:herinner (?:me|mij)(?: eraan)?|zet een herinnering|maak een herinnering|remind me)\s+(.+)$/i.exec(t))) { const w = parseWhen(m[1]); if (w) return tool('reminder', { text: w.rest.replace(/^(aan|om|dat ik|te|to|voor|about)\s+/i, '') || 'Herinnering', when: m[1] }); }
  if ((m = /^(?:open|start|launch|ga naar|go to)\s+(.+)$/i.exec(t)) && !/\b(en|and|dan|then)\b/i.test(m[1])) { const x = m[1].replace(/^(de |het |the )?(app|website|site|programma)\s+/i, ''); if (/^(https?:\/\/)?[\w-]+(\.[\w-]+)+(\/\S*)?$/i.test(x)) return tool('url_open', { url: x }); if (x.split(' ').length <= 4 && matchApp(x, await apps().catch(() => []))) return tool('app_open', { name: x }); const web: Record<string, string> = { youtube: 'youtube.com', gmail: 'mail.google.com', google: 'google.com', netflix: 'netflix.com', github: 'github.com', whatsapp: 'web.whatsapp.com', marktplaats: 'marktplaats.nl', buienradar: 'buienradar.nl' }; if (web[x.toLowerCase()]) return tool('url_open', { url: web[x.toLowerCase()] }); }
  if ((m = /^(?:sluit|stop|close|quit)\s+(.+)$/i.exec(t)) && m[1].split(' ').length <= 3) { if (matchApp(m[1], await apps().catch(() => []))) return tool('app_close', { name: m[1] }); }
  if ((m = /^(?:zet )?(?:het )?(?:volume|geluid)\s*(?:op|naar|to|at)?\s*(\d{1,3})\s*(?:%|procent)?$/i.exec(t)) || (m = /^set (?:the )?volume to (\d{1,3})%?$/i.exec(t))) return tool('media_control', { action: 'volume', value: +m[1] });
  const media: [RegExp, string][] = [[/^((zet )?(het )?(geluid|volume) harder|harder|louder|volume up)$/i, 'harder'], [/^((zet )?(het )?(geluid|volume) zachter|zachter|quieter|volume down)$/i, 'zachter'], [/^(demp|mute|geluid uit|dempen)( het geluid)?$/i, 'dempen'], [/^(pauze|pauzeer|pause|speel( muziek)?( verder)?|play|play music|speel muziek af)( de muziek)?$/i, 'play-pauze'], [/^(volgende( nummer| liedje)?|next( song| track)?)$/i, 'volgende'], [/^(vorige?( nummer| liedje)?|previous( song| track)?)$/i, 'vorige']];
  for (const [re, action] of media) if (re.test(t)) return tool('media_control', { action });
  if (/^(vergrendel|lock)( (de |mijn |the |my )?(computer|pc|scherm|screen))?$/i.test(t)) return tool('lock_screen', {});
  if (/^(systeemstatus|status( van)?( de| mijn| deze)?( computer| pc)?|hoe gaat het met (de|mijn) (computer|pc)|system status)$/i.test(t)) return tool('system_status', {}, (r) => { const d: any = r.data; return `${d.computer}: processor ${d.cpu_percent}%, geheugen ${d.geheugen_percent ?? '?'}% in gebruik, ${d.geheugen_vrij} vrij.${(d.schijven ?? []).slice(0, 3).map((x: any) => ` Schijf ${x.mount ?? x.schijf ?? ''} ${x.percent}% vol.`).join('')}`; });
  if ((m = /^(?:serverstatus|status (?:van )?(?:de |mijn )?server|hoe gaat het met (?:de|mijn) server|server status|how is (?:the|my) server)(?:\s+(\S+))?$/i.exec(t)) && k.servers.rows().length) return tool('server_status', { server: m[1] ?? '' }, (r) => (r.data as any).samenvatting);
  if (/^(draai|maak)( dat| de laatste (wijziging|actie))? (terug|ongedaan)$|^undo$/i.test(t)) return tool('file_undo', {}, () => 'De laatste bestandswijziging is teruggedraaid.');
  if ((m = /^(?:hoeveel is|wat is|bereken|reken uit|calculate|what(?:'s| is))\s+(.+)$/i.exec(t) ?? (/^[\d\s.,()+\-*/x×:%^]+$/.test(t) && /\d\s*[+\-*/x×^%]\s*\d/.test(t) ? ([t, t] as unknown as RegExpExecArray) : null)) && /\d/.test(m[1])) { try { const v = calculate(m[1]); return say(`${m[1].trim()} = ${v.toLocaleString(en ? 'en-GB' : 'nl-NL', { maximumFractionDigits: 8 })}`, 'rekenen'); } catch { /* not a sum: go on */ } }
  const trig = k.skills.matchTrigger(t); if (trig) { const name = k.skills.tools().find((x) => x.name.startsWith(`skill_${trig.skill.replace(/-/g, '_')}__`) && x.name.endsWith(`__${trig.action}`))?.name; if (name) return tool(name, trig.args, (r) => { const d: any = r.data; return typeof d === 'string' ? d : typeof d?.tekst === 'string' ? d.tekst : r.output; }); }
  const auto = k.automation.matchPhrase(t); if (auto) { const r = await k.automation.fire(auto.id, { reden: 'gezegd', tekst: t }); return say(r.status === 'gelukt' ? r.output || `${auto.name} is uitgevoerd.` : `${auto.name}: ${r.output}`, 'automatisering', r.status === 'gelukt'); }
  return null;
}
