const gb = (n) => `${(n / 1073741824).toFixed(1).replace('.', ',')} GB`;
actions.rapport = async function ({ server = '' }, jarvis) {
  const s = await jarvis.server.status(server), punten = [];
  if (s.cpu > 85) punten.push(`De processor is erg druk (${s.cpu}%). Drukste proces: ${s.top[0] ? s.top[0].name : 'onbekend'}.`);
  if (s.load[1] > s.cpus * 1.5) punten.push(`De belasting (${s.load[1]}) is hoog voor ${s.cpus} processorkernen.`);
  if (s.ram.percent > 88) punten.push(`Het werkgeheugen is bijna vol: ${gb(s.ram.used)} van ${gb(s.ram.total)}.`);
  if (s.swap.total && s.swap.used / s.swap.total > 0.6) punten.push('Er wordt veel wisselgeheugen gebruikt; dat maakt de server traag.');
  for (const d of s.disks) { if (d.percent > 85) punten.push(`Schijf ${d.mount} is ${d.percent}% vol, nog ${gb(d.total - d.used)} vrij.`); if (d.inodes > 85) punten.push(`Schijf ${d.mount} heeft bijna geen ruimte meer voor nieuwe bestanden (${d.inodes}% inodes).`); }
  for (const f of s.failed) punten.push(`De service ${f} is mislukt. Vraag: “logs van ${f}”.`);
  if (s.docker) { for (const c of s.docker.unhealthy) punten.push(`Container ${c} is ongezond of start steeds opnieuw.`); }
  if (s.temp && s.temp > 80) punten.push(`De temperatuur is hoog: ${s.temp} graden.`);
  if (s.reboot) punten.push('Een herstart is nodig om updates af te ronden.');
  let fouten = 0; try { fouten = (await jarvis.server.logs(server, { errors: true, lines: 50 })).split('\n').filter((l) => /^\d{4}-/.test(l)).length; } catch (e) { jarvis.log('logs niet leesbaar', e.message); }
  return { server: s.host, status: { cpu: s.cpu, geheugen: s.ram.percent, schijven: s.disks.map((d) => ({ schijf: d.mount, percent: d.percent })), draait: s.uptime, containers: s.docker }, punten, recente_fouten: fouten, tekst: `${s.host} (${s.os}) draait ${s.uptime}. Processor ${s.cpu}%, geheugen ${s.ram.percent}%. ${punten.length ? `Aandachtspunten: ${punten.join(' ')}` : 'Alles ziet er goed uit.'}${fouten ? ` In de logboeken staan ${fouten} recente foutregels.` : ''}` };
};
actions.docker = async function ({ server = '' }, jarvis) {
  const s = await jarvis.server.status(server); if (!s.docker) throw new Error('Docker is niet gevonden op deze server.');
  const d = s.docker; return { ...d, tekst: `${d.running} van ${d.total} containers draaien.${d.unhealthy.length ? ` Ongezond: ${d.unhealthy.join(', ')}.` : ''}${d.stopped.length ? ` Gestopt: ${d.stopped.join(', ')}.` : ''}` };
};
