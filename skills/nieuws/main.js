const NOS = { algemeen: 'nosnieuwsalgemeen', binnenland: 'nosnieuwsbinnenland', buitenland: 'nosnieuwsbuitenland', politiek: 'nosnieuwspolitiek', economie: 'nosnieuwseconomie', tech: 'nosnieuwstech', sport: 'nossportalgemeen' };
const NU = { algemeen: 'Algemeen', economie: 'Economie', sport: 'Sport', tech: 'Tech' };
const schoon = (s) => s.replace(/<!\[CDATA\[([\s\S]*?)\]\]>/g, '$1').replace(/<[^>]+>/g, '').replace(/&amp;/g, '&').replace(/&quot;/g, '"').replace(/&#39;|&apos;/g, "'").replace(/&lt;/g, '<').replace(/&gt;/g, '>').trim();
const veld = (item, naam) => { const m = new RegExp(`<${naam}[^>]*>([\\s\\S]*?)</${naam}>`).exec(item); return m ? schoon(m[1]) : ''; };

actions.koppen = async function ({ aantal = 5, onderwerp = 'algemeen' }, jarvis) {
  const o = String(onderwerp).toLowerCase(), bron = jarvis.settings.bron === 'nu' && NU[o] ? 'NU.nl' : 'NOS';
  if (!NOS[o]) throw new Error(`Kies een onderwerp: ${Object.keys(NOS).join(', ')}.`);
  const r = await jarvis.http.get(bron === 'NOS' ? `https://feeds.nos.nl/${NOS[o]}` : `https://www.nu.nl/rss/${NU[o]}`);
  if (!r.ok) throw new Error(`${bron} gaf fout ${r.status}.`);
  const berichten = (r.text.match(/<item>[\s\S]*?<\/item>/g) || []).slice(0, aantal).map((i) => ({ titel: veld(i, 'title'), link: veld(i, 'link'), tijd: veld(i, 'pubDate') }));
  if (!berichten.length) throw new Error(`${bron} gaf nu geen berichten.`);
  return { bron, berichten, tekst: `Het laatste nieuws van ${bron}: ${berichten.map((b, i) => `${i + 1}. ${b.titel}`).join(' ')}` };
};
