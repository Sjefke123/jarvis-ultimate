actions.grootste = async function ({ map = '~', aantal = 10 }, jarvis) {
  const l = await jarvis.files.search({ root: map, minMb: 20, sort: 'grootte', limit: aantal });
  return { map, bestanden: l, tekst: l.length ? `Grootste bestanden: ${l.slice(0, 5).map((f) => `${f.path.split(/[\\/]/).pop()} (${f.size})`).join(', ')}.` : 'Geen bestanden groter dan 20 MB gevonden.' };
};
actions.oude_downloads = async function ({ dagen = 60 }, jarvis) {
  const grens = jarvis.now().getTime() - dagen * 86400000, l = (await jarvis.files.list('Downloads')).filter((f) => f.type === 'bestand' && Date.parse(f.modified) < grens), totaal = l.reduce((n, f) => n + (f.size || 0), 0);
  return { aantal: l.length, bestanden: l.slice(0, 100), tekst: l.length ? `${l.length} downloads zijn ouder dan ${dagen} dagen, samen ${(totaal / 1048576).toFixed(0)} MB. Zeg welke weg mogen; ze gaan eerst naar de prullenbak van JARVIS.` : `Er zijn geen downloads ouder dan ${dagen} dagen.` };
};
