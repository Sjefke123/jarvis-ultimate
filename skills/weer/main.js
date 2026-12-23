const CODES = { 0: 'onbewolkt', 1: 'vrijwel onbewolkt', 2: 'half bewolkt', 3: 'bewolkt', 45: 'mist', 48: 'aanvriezende mist', 51: 'lichte motregen', 53: 'motregen', 55: 'dichte motregen', 56: 'ijzel', 57: 'ijzel', 61: 'lichte regen', 63: 'regen', 65: 'zware regen', 66: 'ijzel', 67: 'zware ijzel', 71: 'lichte sneeuw', 73: 'sneeuw', 75: 'zware sneeuw', 77: 'korrelsneeuw', 80: 'lichte buien', 81: 'buien', 82: 'zware buien', 85: 'sneeuwbuien', 86: 'zware sneeuwbuien', 95: 'onweer', 96: 'onweer met hagel', 99: 'zwaar onweer met hagel' };
const beaufort = (kmh) => [1, 6, 12, 20, 29, 39, 50, 62, 75, 89, 103, 118].filter((g) => kmh >= g).length;

actions.nu = async function ({ stad, dagen = 3 }, jarvis) {
  const plaats = (stad || jarvis.settings.plaats || '').replace(/^(de |het )?(plaats|stad) /i, '').trim();
  if (!plaats) throw new Error('Welke plaats bedoel je? Je kunt een vaste plaats instellen bij deze skill.');
  const geo = (await jarvis.http.get(`https://geocoding-api.open-meteo.com/v1/search?count=1&language=nl&name=${encodeURIComponent(plaats)}`)).json();
  const p = geo.results && geo.results[0];
  if (!p) throw new Error(`Ik kan de plaats “${plaats}” niet vinden.`);
  const r = await jarvis.http.get(`https://api.open-meteo.com/v1/forecast?latitude=${p.latitude}&longitude=${p.longitude}&current=temperature_2m,apparent_temperature,weather_code,wind_speed_10m,precipitation&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max,sunrise,sunset&timezone=auto&forecast_days=${dagen}`);
  if (!r.ok) throw new Error(`De weerdienst gaf fout ${r.status}.`);
  const w = r.json(), c = w.current, d = w.daily;
  const verwachting = d.time.map((dag, i) => ({ dag, weer: CODES[d.weather_code[i]] || 'onbekend', min: Math.round(d.temperature_2m_min[i]), max: Math.round(d.temperature_2m_max[i]), regenkans: d.precipitation_probability_max[i] }));
  const nu = { temperatuur: Math.round(c.temperature_2m), voelt_als: Math.round(c.apparent_temperature), weer: CODES[c.weather_code] || 'onbekend', wind_bft: beaufort(c.wind_speed_10m) };
  const v = verwachting[0], m = verwachting[1];
  return { plaats: p.name, land: p.country, nu, verwachting, tekst: `In ${p.name} is het nu ${nu.temperatuur} graden en ${nu.weer}, windkracht ${nu.wind_bft}. Vandaag wordt het ${v.min} tot ${v.max} graden met ${v.regenkans}% kans op regen.${m ? ` Morgen ${m.weer}, ${m.min} tot ${m.max} graden.` : ''}` };
};
