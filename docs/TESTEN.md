# Testen

## Zelf uitvoeren

| Opdracht | Wat |
|---|---|
| `npm run typecheck` | Typecontrole van kern en dashboard |
| `npm test` | Unit-, beveiligings-, AI-, geheugen-, skill- en servertests |
| `node core/test/voice-live.mjs` | Heel gesprek via spraak tegen een draaiende JARVIS |
| `npm run test:ui` | Dashboard in een echte browser |
| `cd desktop && npm ci && xvfb-run -a npm test` | Desktop-app met echte kern (Playwright nodig) |
| `node desktop/test/packaged.mjs <programma>` | De verpakte desktop-app |
| `jarvis selftest` | Zelftest van een geïnstalleerde versie |

De servertest start een echte OpenSSH-server en heeft root nodig; anders wordt hij overgeslagen en gemeld.

GitHub Actions ([`build.yml`](../.github/workflows/build.yml)) herhaalt dit op Linux en Windows, installeert het pakket als systeemdienst, bouwt de desktop-apps en installeert de APK in een Android-emulator. Een release verschijnt alleen als alles slaagt.

## Installatie, bijwerken en desktop

Lokaal uitgevoerd op Ubuntu 24.04:

| Test | Uitkomst |
|---|---|
| Installeren als gebruiker, zelftest, starten, stoppen | geslaagd |
| Verkeerd controlegetal of mislukte zelftest | geweigerd, niets veranderd |
| Echte update 1.0.0 → 1.0.1 vanaf een lokaal adres, met herstart | geslaagd |
| Nieuwe versie die direct crasht | vorige versie kwam vanzelf terug |
| `jarvis rollback` en `--uninstall` met behoud van gegevens | geslaagd |
| Desktop-app: starten, afscherming, aanmelden, herstart na crash, afsluiten | geslaagd |
| Hoofdsleutel in de sleutelbos van het systeem (gnome-keyring) | geslaagd |
| Pakketten `.AppImage` en `.deb` bouwen | geslaagd |
| systemd-dienst, `install.ps1`, Windows-installatieprogramma | niet lokaal te testen; dat doet GitHub Actions |

## Uitslagen

Laatste ronde: 23 december 2026, Ubuntu 24.04.

| Onderdeel | Uitkomst |
|---|---|
| Automatische tests van de kern (`npm test`) | 48 geslaagd, 0 mislukt |
| Dashboard in Chromium, 40 schermen op computer- en telefoonbreedte | 276 controles geslaagd, 0 mislukt |
| Desktop-app met echte kern | 8 controles geslaagd |
| Echt lokaal model (Qwen3.5 0.8B via llama.cpp) | gesprek geslaagd |
| Echte FreeLLMAPI-server met een lokaal model erachter | aanbiedertest en tool-aanroepen geslaagd; uitval → automatisch over op lokaal |
| Spraak offline: spreken, verstaan, “Hé Jarvis”, antwoord | geslaagd, met computerstemmen als spreker |
| Zonder wekwoord praten in wekwoordstand | geen reactie, zoals bedoeld |
| Serverbeheer | tegen een echte OpenSSH-server |
| n8n, Home Assistant, MCP, eigen API | tegen een nagebouwde server met hetzelfde protocol |

De AI-antwoorden in de automatische tests komen van een vaste testserver, zodat fouten precies na te spelen zijn.

## Android

Uitgevoerd met de ondertekende APK 1.0.1 in een virtuele Android 9 (x86_64). De AI-antwoorden kwamen van een vaste testserver.

| Test | Uitkomst |
|---|---|
| Automatische tests van de app, met een echte SSH-server | 37 geslaagd, 0 mislukt |
| Installeren over 1.0.0 heen, met behoud van gegevens | geslaagd |
| Kiezen wat JARVIS mag bedienen, en een onderdeel uitzetten | geslaagd |
| Toestemming vragen; zonder antwoord gebeurt er niets | geslaagd |
| Mediavolume echt wijzigen via een opdracht | geslaagd |
| Skill laten maken: ingebouwde fout gevonden, hersteld, getest, geïnstalleerd en gebruikt | geslaagd |
| Zwevend logo boven een andere app: slepen, één keer tikken om te luisteren, twee keer voor de balk | geslaagd |
| Opdracht typen en toestemming vragen in de zwevende balk | geslaagd |
| Computer koppelen via SSH met vingerafdruk, eigen sleutel en live cijfers | geslaagd |
| Volledige toegang aanzetten en na toestemming als root een bestand schrijven | geslaagd |
| Alle 14 aangeboden modellen vindbaar bij de bron | geslaagd |
| Gesprek met echt geluid: ingesproken zin → verstaan (Whisper) → antwoord → uitgesproken door de ingebouwde stem, opgenomen en teruggehoord | geslaagd, alle zinnen |
| Microfoon gaat pas na het spreken weer open en stopt na twee keer stilte | geslaagd |
| “Zet het mediavolume op dertig procent” inspreken terwijl “Hey JARVIS” aanstaat | geslaagd, zonder AI uitgevoerd |
| Spraakherkenning van de telefoon faalt met fout 5: JARVIS neemt het over met de ingebouwde herkenning en voert de ingesproken opdracht uit, zonder server | geslaagd |
| Wekmodel uit de app met dezelfde instellingen: “Hey Jarvis” op drie gevoeligheden, met en zonder ruis | steeds herkend, geen valse meldingen bij andere zinnen; getest op de computer |

## Niet aangetoond

- “Hey JARVIS” doorlopend op een telefoon: de virtuele telefoon rekent te traag om live mee te luisteren.
- Op Android: een echte telefoon, een echte stem, een model dat op de telefoon zelf draait (daarvoor is een ARM-telefoon nodig), Android 10 en nieuwer buiten GitHub Actions, en een Mac of Windows-computer via SSH.
- Apps maken via een echt GitHub-account.

- Een echte menselijke stem, echte microfoon en rumoer. Whisper base maakt in het Nederlands af en toe fouten (“12 K7” in plaats van “twaalf keer zeven”).
- Gratis online modellen achter FreeLLMAPI; daarvoor zijn eigen sleutels nodig.
- Een echte n8n-, Home Assistant- of GitHub-omgeving en een echte Debian-server met Docker.
- Modellen downloaden vanaf Hugging Face; die site was in de bouwomgeving geblokkeerd. Controlegetallen worden bij elke download gecontroleerd.
- Een videokaart, macOS en ARM-computers.
- Skills laten maken door een klein lokaal model. De Skill Factory is met vaste modelantwoorden getest; de kwaliteit hangt van het gekozen model af.
