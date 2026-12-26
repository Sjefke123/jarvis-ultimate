actions.tot = async function ({ datum }) {
  const m = /^\s*(\d{1,2})[-/ ](\d{1,2})(?:[-/ ](\d{4}))?\s*$/.exec(String(datum)) || [];
  const d = Number(m[1]), mo = Number(m[2]); if (!d || !mo || d > 31 || mo > 12) throw new Error('Schrijf de datum als dag-maand, bijvoorbeeld 25-12.');
  const nu = new Date(), vandaag = Date.UTC(nu.getFullYear(), nu.getMonth(), nu.getDate()); let jaar = m[3] ? Number(m[3]) : nu.getFullYear();
  if (!m[3] && Date.UTC(jaar, mo - 1, d) < vandaag) jaar++;
  const doel = Date.UTC(jaar, mo - 1, d); if (new Date(doel).getUTCDate() !== d) throw new Error('Die datum bestaat niet. Schrijf dag-maand.');
  const n = Math.round((doel - vandaag) / 86400000);
  return { dagen: n, tekst: n === 0 ? 'Dat is vandaag!' : n < 0 ? `Dat was ${-n} dagen geleden.` : `Nog ${n} ${n === 1 ? 'dag' : 'dagen'}.` };
};
