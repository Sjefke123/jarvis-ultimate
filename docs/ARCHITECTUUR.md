# Architectuur

```
 Desktop (Electron)   Browser        Android (Kotlin)     andere computer (jarvis node)
        \                |                  |                       /
         \____________ HTTP(S) API + WebSocket, poort 7700 ________/
                                   |
                              JARVIS-kern
   gesprek → directe antwoorden → agents → tools → toestemming → uitvoering
      |            |                |         |          |
   geheugen     AI-router        taken     skills     audit
      |            |                      (zandbak)      |
   SQLite   online / lokale AI                        kluis
```

## Uitgangspunten

- **Eén kern, veel vensters.** Alle apps gebruiken dezelfde [API](API.md), identiteit, instellingen, skills en geheugen.
- **Weinig afhankelijkheden.** Node.js met ingebouwde SQLite, plus `ws`, `ssh2`, QuickJS en optioneel sherpa-onnx voor offline spraak.
- **Niets verplicht.** Zonder lokaal model, zonder online aanbieder of zonder spraak blijft de rest werken. Er is geen Claude Code nodig.

## Onderdelen

| Map | Taak |
|---|---|
| `core/src/lib` | HTTP-server, database, logboek, taken, apparaten |
| `core/src/security` | Kluis, aanmelden, permissies, audit, netwerk- en opdrachtcontrole |
| `core/src/ai` | Aanbieders, hardwaredetectie, lokale engine, router |
| `core/src/memory` | Geheugen met zoeken op betekenis, leren |
| `core/src/agents` | Agents, uitvoering, gesprek |
| `core/src/tools` | Bestanden, computer, web, browser |
| `core/src/skills` | Zandbak, scanner, opslag, Skill Factory, marktplaats, niveaus |
| `core/src/automation` | Planner, gebeurtenissen, voorwaarden, acties |
| `core/src/server` | Servers via SSH |
| `core/src/integrations` | n8n, Home Assistant, GitHub, MCP, eigen API's |
| `core/src/projects` | Projectbouwer |
| `core/src/voice` | Wekwoord, spraakherkenning en stem |
| `core/src/maintenance` | Controle, back-up, bijwerken |
| `core/src/api` | Routes en WebSockets |
| `dashboard`, `desktop`, `android` | De apps |
| `scripts/launcher.mjs` | Start de actieve versie, herstart na een crash en draait een mislukte update terug |

## Een vraag van begin tot eind

1. Wat zonder AI kan (rekenen, tijd, een zin die bij een skill hoort) wordt direct beantwoord.
2. Anders gaat de vraag naar Main JARVIS of direct naar een passende specialist.
3. De router filtert modellen op wat de taak nodig heeft en rangschikt ze op kwaliteit, gemeten snelheid, geheugen, storingen en accustand. Lukt een model niet, dan volgt het volgende.
4. Tools lopen altijd via de permissiecontrole. Een limiet op stappen, delegaties, tokens en herhaling voorkomt eindeloze lussen.
5. Na een complexe taak controleert JARVIS het resultaat, herstelt zo nodig en onthoudt een werkwijze die slaagde.

## Lokale modellen

JARVIS bepaalt processor, werkgeheugen en videogeheugen en toont welke modellen passen, de snelste bovenaan. De engine is een officiële build van llama.cpp, gecontroleerd met SHA-256, en start alleen als er een model nodig is. Na tien minuten zonder gebruik wordt een model uit het geheugen gehaald. Op een laptop kiest de router onder een instelbare accustand niet meer vanzelf voor een lokaal model, tenzij hij oplaadt.

Of een aanbieder **lokaal** is, wordt gecontroleerd en niet afgeleid uit het adres: een doorgeefdienst op `127.0.0.1` zoals FreeLLMAPI geldt als online.

## Processen

De kern is één proces. Skills draaien in aparte werkthreads met grenzen, offline spraak in een apart proces en lokale modellen in `llama-server`. Een crash daarvan raakt de kern niet.

## Versies

```
programmamap/
  launcher.mjs   current.txt   previous.txt   probation.txt
  versions/1.0.0/{dist,node_modules,package.json}
```

`current.txt` bepaalt de actieve versie. Na een update staat die in `probation.txt`. Stopt hij binnen 45 seconden met een fout, dan zet de launcher de vorige versie terug. Afsluitcode 75 betekent “opnieuw starten”.

De desktop-app bevat dezelfde kern en start die als apart proces. Per start maakt hij een nieuw lokaal token, zodat je in het venster niet apart hoeft aan te melden.
