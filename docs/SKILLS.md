# Skills

Een skill is een klein programma met een beschrijving, permissies, acties, tests en uitleg. Zodra hij is geïnstalleerd, kunnen het gesprek, alle agents en automatiseringen hem gebruiken.

## Laten maken

Zeg bijvoorbeeld: *“Maak een skill die de waterstand bij Lobith opzoekt.”* De Skill Factory doorloopt twaalf stappen: begrijpen, bestaande skills bekijken, bepalen wat ontbreekt, ontwerpen, permissies kiezen, code en tests schrijven, geïsoleerd testen (met hooguit vier herstelrondes), veiligheid controleren, toestemming vragen, installeren, documenteren en beschikbaar maken. Slaagt een skill niet voor zijn tests, dan wordt hij niet geïnstalleerd.

De kwaliteit hangt af van het gebruikte model. Heel kleine lokale modellen zijn vaak niet sterk genoeg om code te schrijven.

Je kunt skills ook verbeteren, combineren, uitzetten, exporteren, importeren en terugzetten naar een eerdere versie.

## Marktplaats

De marktplaats toont de meegeleverde skills en skills uit bronnen die je zelf toevoegt (een `index.json` op een https-adres). Voor installatie zie je permissies, hosts, scanresultaat, code en testuitslag. Klopt het controlegetal niet, dan stopt de installatie.

## Skillwinkel op de telefoon

**Meer → Skills → Skillwinkel.** Je ziet de skills die met de app meekomen en de skills uit `marketplace/` in deze repository. Installeren kan zonder account. Een opgehaalde skill moet precies het controlegetal hebben dat in de winkel staat, en zijn tests moeten slagen.

**Zelf publiceren:** open een skill en kies *In de skillwinkel zetten*. JARVIS controleert eerst of er geen sleutels, wachtwoorden, e-mailadressen, telefoonnummers of adressen uit je eigen netwerk in staan. Daarna zie je alles wat openbaar wordt en pas na “Ja” gaat het naar `marketplace/community.json`. Dit kan alleen met een GitHub-koppeling die in deze repository mag schrijven. Anderen gebruiken **Delen**.

## Zelf schrijven

```
mijn-skill/
  skill.json   wie ben ik, wat mag ik
  main.js      code
  tests.json   tests met nagebootste diensten
  SKILL.md     uitleg
```

```json
{
  "id": "begroeting", "name": "Begroeting", "description": "Zegt iemand gedag.", "category": "Overig", "version": "1.0.0",
  "permissions": [], "hosts": [],
  "actions": { "groet": { "description": "Groet iemand bij naam", "params": { "naam": { "type": "string", "description": "Wie" } }, "required": ["naam"], "readonly": true, "triggers": ["groet {naam}"] } }
}
```

```js
actions.groet = async function (args, jarvis) {
  return { tekst: `Hallo ${args.naam}!` };
};
```

```json
[{ "name": "groet bij naam", "action": "groet", "args": { "naam": "Noor" }, "expect": { "path": { "tekst": "Hallo Noor!" } } }]
```

`triggers` starten een actie zonder AI. In `jarvis` zitten onder andere `http`, `files`, `shell`, `server`, `system`, `ai`, `memory`, `store`, `settings`, `notify` en `skill`; elk onderdeel vraagt de bijbehorende permissie. Voorbeelden staan in [`skills/`](../skills) en [`marketplace/src/`](../marketplace/src). `node scripts/market.mjs` bouwt de marktplaatslijst opnieuw.
