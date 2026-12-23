const NAMEN = { euro: 'EUR', "euro's": 'EUR', dollar: 'USD', dollars: 'USD', pond: 'GBP', ponden: 'GBP', pounds: 'GBP', yen: 'JPY', frank: 'CHF', franken: 'CHF', kroon: 'SEK', kronen: 'SEK', lira: 'TRY', roepie: 'INR', yuan: 'CNY', zloty: 'PLN', real: 'BRL', rand: 'ZAR' };
const code = (s) => { const t = String(s).trim().toLowerCase(); const c = NAMEN[t] || t.toUpperCase(); if (!/^[A-Z]{3}$/.test(c)) throw new Error(`Ik ken de valuta “${s}” niet. Gebruik een afkorting zoals EUR of USD.`); return c; };

actions.omrekenen = async function ({ bedrag = 1, van, naar = 'EUR' }, jarvis) {
  const a = code(van), b = code(naar);
  if (a === b) return { bedrag, van: a, naar: b, uitkomst: bedrag, tekst: `${bedrag} ${a} is ${bedrag} ${b}.` };
  const r = await jarvis.http.get(`https://api.frankfurter.dev/v1/latest?base=${a}&symbols=${b}`);
  if (r.status === 404 || r.status === 422) throw new Error(`Voor ${a} naar ${b} is geen koers bekend.`);
  if (!r.ok) throw new Error(`De koersdienst gaf fout ${r.status}.`);
  const j = r.json(), koers = j.rates[b], uitkomst = Math.round(bedrag * koers * 100) / 100;
  return { bedrag, van: a, naar: b, koers, datum: j.date, uitkomst, tekst: `${bedrag} ${a} is ${uitkomst.toFixed(2).replace('.', ',')} ${b} (koers van ${j.date}).` };
};
