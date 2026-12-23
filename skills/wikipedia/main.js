async function zoek(taal, q, jarvis) {
  const s = (await jarvis.http.get(`https://${taal}.wikipedia.org/w/api.php?action=query&list=search&format=json&srlimit=1&srsearch=${encodeURIComponent(q)}`)).json();
  const hit = s.query && s.query.search && s.query.search[0];
  if (!hit) return null;
  const r = await jarvis.http.get(`https://${taal}.wikipedia.org/api/rest_v1/page/summary/${encodeURIComponent(hit.title.replace(/ /g, '_'))}`);
  if (!r.ok) return null;
  const j = r.json();
  return j.extract ? { titel: j.title, uitleg: j.extract, bron: (j.content_urls && j.content_urls.desktop.page) || `https://${taal}.wikipedia.org/wiki/${encodeURIComponent(hit.title)}`, taal } : null;
}
actions.uitleg = async function ({ onderwerp }, jarvis) {
  const talen = jarvis.lang === 'en' ? ['en', 'nl'] : ['nl', 'en'];
  for (const t of talen) { const r = await zoek(t, onderwerp, jarvis); if (r) return { ...r, tekst: `${r.uitleg} (Bron: Wikipedia, ${r.titel})` }; }
  throw new Error(`Wikipedia heeft niets gevonden over “${onderwerp}”.`);
};
