actions.gooi = async function ({ wat, aantal }) {
  if (/munt|kop/i.test(String(wat || ''))) { const k = Math.random() < 0.5 ? 'kop' : 'munt'; return { uitkomst: k, tekst: `Het is ${k}.` }; }
  const n = aantal === undefined ? 1 : Number(aantal); if (!Number.isInteger(n) || n < 1 || n > 10) throw new Error('Kies 1 tot 10 dobbelstenen.');
  const g = Array.from({ length: n }, () => 1 + Math.floor(Math.random() * 6)), som = g.reduce((a, b) => a + b, 0);
  return { worp: g, som, tekst: n === 1 ? `Je gooide ${g[0]}.` : `Je gooide ${g.join(', ')}. Samen ${som}.` };
};
