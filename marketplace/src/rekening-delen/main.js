actions.verdeel = async function ({ bedrag, personen, fooi }) {
  const b = Number(String(bedrag).replace(',', '.').replace(/[^0-9.]/g, '')), p = Number(personen), f = fooi === undefined ? 0 : Number(fooi);
  if (!(b > 0)) throw new Error('Geef een bedrag groter dan nul.'); if (!Number.isInteger(p) || p < 1 || p > 100) throw new Error('Kies 1 tot 100 personen.'); if (!(f >= 0 && f <= 100)) throw new Error('Fooi is 0 tot 100 procent.');
  const totaal = b * (1 + f / 100), ieder = Math.ceil((totaal / p) * 100 - 1e-9) / 100, geld = (x) => x.toFixed(2).replace('.', ',');
  return { totaal: geld(totaal), ieder: geld(ieder), tekst: `Ieder betaalt ${geld(ieder)} euro. Samen ${geld(totaal)} euro.` };
};
