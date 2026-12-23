actions.status = async function ({ adres, bedrock = false }, jarvis) {
  const a = (adres || jarvis.settings.adres || '').trim(); if (!/^[\w.-]+(:\d+)?$/.test(a)) throw new Error('Geef het adres van de server op.');
  const j = (await jarvis.http.get(`https://api.mcsrvstat.us/${bedrock ? 'bedrock/' : ''}3/${encodeURIComponent(a)}`)).json();
  if (!j.online) return { adres: a, online: false, tekst: `${a} is offline of niet bereikbaar.` };
  const namen = ((j.players && j.players.list) || []).map((p) => p.name); return { adres: a, online: true, versie: j.version, spelers: j.players ? j.players.online : 0, max: j.players ? j.players.max : 0, namen, tekst: `${a} is online met ${j.players ? j.players.online : 0} van ${j.players ? j.players.max : 0} spelers${namen.length ? `: ${namen.slice(0, 10).join(', ')}` : ''}.` };
};
