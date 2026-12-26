actions.kies = async function ({ opties }) {
  const l = String(opties).split(/,| of | or | en /i).map((x) => x.trim()).filter(Boolean); if (l.length < 2) throw new Error('Geef minstens twee opties.');
  const k = l[Math.floor(Math.random() * l.length)]; return { keuze: k, tekst: `Ik kies ${k}.` };
};
