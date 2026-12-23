function pasen(j) { const a = j % 19, b = Math.floor(j / 100), c = j % 100, d = Math.floor(b / 4), e = b % 4, f = Math.floor((b + 8) / 25), g = Math.floor((b - f + 1) / 3), h = (19 * a + b - d - g + 15) % 30, i = Math.floor(c / 4), k = c % 4, l = (32 + 2 * e + 2 * i - h - k) % 7, m = Math.floor((a + 11 * h + 22 * l) / 451), n = h + l - 7 * m + 114; return Date.UTC(j, Math.floor(n / 31) - 1, (n % 31) + 1); }
const DAG = 86400000, iso = (t) => new Date(t).toISOString().slice(0, 10);
const WEEK = ['zondag', 'maandag', 'dinsdag', 'woensdag', 'donderdag', 'vrijdag', 'zaterdag'], MAAND = ['januari', 'februari', 'maart', 'april', 'mei', 'juni', 'juli', 'augustus', 'september', 'oktober', 'november', 'december'];
const mooi = (d) => { const x = new Date(d + 'T00:00:00Z'); return `${WEEK[x.getUTCDay()]} ${x.getUTCDate()} ${MAAND[x.getUTCMonth()]} ${x.getUTCFullYear()}`; };
function jaarlijst(j) {
  const p = pasen(j), koning = new Date(Date.UTC(j, 3, 27)).getUTCDay() === 0 ? 26 : 27;
  return [['Nieuwjaarsdag', Date.UTC(j, 0, 1)], ['Goede Vrijdag', p - 2 * DAG], ['Eerste paasdag', p], ['Tweede paasdag', p + DAG], ['Koningsdag', Date.UTC(j, 3, koning)], ['Bevrijdingsdag', Date.UTC(j, 4, 5)], ['Hemelvaartsdag', p + 39 * DAG], ['Eerste pinksterdag', p + 49 * DAG], ['Tweede pinksterdag', p + 50 * DAG], ['Sinterklaas', Date.UTC(j, 11, 5)], ['Eerste kerstdag', Date.UTC(j, 11, 25)], ['Tweede kerstdag', Date.UTC(j, 11, 26)], ['Oudjaarsdag', Date.UTC(j, 11, 31)]].map(([naam, t]) => ({ naam, datum: iso(t) }));
}
const jaarNu = () => new Date().getFullYear();
actions.lijst = async function ({ jaar }) { const j = jaar || jaarNu(); if (j < 1900 || j > 2200) throw new Error('Kies een jaar tussen 1900 en 2200.'); const dagen = jaarlijst(j); return { jaar: j, dagen, tekst: dagen.map((d) => `${d.naam}: ${mooi(d.datum)}`).join('; ') }; };
actions.wanneer = async function ({ dag, vandaag }) {
  const q = String(dag).toLowerCase().replace(/^(het|de) /, '').replace(/^kerst(mis)?$/, 'eerste kerst').replace(/^pasen$/, 'eerste paas').replace(/^pinksteren$/, 'eerste pinkster').replace(/^oud en nieuw$/, 'oudjaar').replace(/^hemelvaart$/, 'hemelvaart'), nu = vandaag || iso(Date.now());
  const j = +nu.slice(0, 4), hit = [...jaarlijst(j), ...jaarlijst(j + 1)].find((d) => d.naam.toLowerCase().includes(q) && d.datum >= nu);
  if (!hit) throw new Error(`Ik ken geen feestdag met de naam “${dag}”.`);
  const over = Math.round((Date.parse(hit.datum) - Date.parse(nu)) / DAG); return { ...hit, over_dagen: over, tekst: `${hit.naam} is op ${mooi(hit.datum)}${over === 0 ? ', dat is vandaag' : over === 1 ? ', dat is morgen' : `, over ${over} dagen`}.` };
};
