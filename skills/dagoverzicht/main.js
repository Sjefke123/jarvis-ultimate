const deel = async (jarvis, naam, skill, actie, args) => { try { const r = await jarvis.skill(skill, actie, args); return { naam, tekst: r.tekst }; } catch (e) { return { naam, fout: e.message }; } };
actions.overzicht = async function (_a, jarvis) {
  const s = jarvis.settings, uur = jarvis.now().getHours(), taken = [];
  if (s.weer) taken.push(deel(jarvis, 'weer', 'weer', 'nu', { dagen: 2 })); if (s.nieuws) taken.push(deel(jarvis, 'nieuws', 'nieuws', 'koppen', { aantal: 3 })); if (s.server) taken.push(deel(jarvis, 'server', 'serverrapport', 'rapport', {})); taken.push(deel(jarvis, 'boodschappen', 'lijstjes', 'lijst', {}));
  const delen = await Promise.all(taken), goed = delen.filter((d) => d.tekst && !/lijst is leeg/.test(d.tekst)), datum = jarvis.now().toLocaleDateString ? jarvis.now().toISOString().slice(0, 10) : '';
  return { datum, delen, tekst: `${uur < 12 ? 'Goedemorgen' : uur < 18 ? 'Goedemiddag' : 'Goedenavond'}! ${goed.length ? goed.map((d) => d.tekst).join('\n') : 'Er is nu niets bijzonders te melden.'}` };
};
