actions.zoek = async function ({ postcode }, jarvis) {
  const r = await jarvis.http.get(`https://api.pdok.nl/bzk/locatieserver/search/v3_1/free?rows=5&fq=type:(adres OR postcode OR weg)&q=${encodeURIComponent(postcode)}`); if (!r.ok) throw new Error(`PDOK gaf fout ${r.status}.`);
  const l = r.json().response.docs.map((d) => ({ adres: d.weergavenaam, gemeente: d.gemeentenaam, provincie: d.provincienaam })); if (!l.length) throw new Error(`Niets gevonden voor “${postcode}”.`); return { resultaten: l, tekst: `${postcode}: ${l[0].adres}, gemeente ${l[0].gemeente}.` };
};
