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

Uitgevoerd met de ondertekende APK 1.0.2 in een virtuele Android 9 (x86_64). De AI-antwoorden kwamen van een vaste testserver.

| Test | Uitkomst |
|---|---|
| Automatische tests van de app, met een echte SSH-server | 64 geslaagd, 0 mislukt |
| Installeren over de vorige versie heen, met behoud van gegevens | geslaagd |
| Kiezen wat JARVIS mag bedienen, en een onderdeel uitzetten | geslaagd |
| Toestemming vragen; zonder antwoord gebeurt er niets | geslaagd |
| Mediavolume echt wijzigen via een opdracht | geslaagd |
| Skill laten maken: ingebouwde fout gevonden, hersteld, getest, geïnstalleerd en gebruikt | geslaagd |
| Zwevend logo boven een andere app: slepen, één keer tikken om te luisteren, twee keer voor de balk | geslaagd |
| Opdracht typen en toestemming vragen in de zwevende balk | geslaagd |
| Meer online AI's (versie 1.0.3): eerste onbereikbaar, tweede aan de limiet | de derde gaf antwoord; de volgende vraag ging er direct heen |
| Wifi uit en weer aan terwijl de app open staat (1.0.3) | JARVIS ziet het direct en gaat vanzelf weer online. Het model op de telefoon zelf draait niet in dit testtoestel; die volgorde is alleen met automatische tests gecontroleerd |
| Computer koppelen via SSH met vingerafdruk, eigen sleutel en live cijfers | geslaagd |
| Volledige toegang aanzetten en na toestemming als root een bestand schrijven | geslaagd |
| Alle 14 aangeboden modellen vindbaar bij de bron | geslaagd |
| “Jarvis, hoe laat is het?” uitspreken boven een andere app, zonder te tikken | geslaagd: verstaan en juist beantwoord |
| Meekijken: vraag over het scherm boven de klok-app | geslaagd: precies de tekst van dat scherm, en de AI kreeg geen gereedschap |
| Meekijken: gewone vraag boven dezelfde app | er werd niet gekeken; Android meldt nul geabonneerde schermgebeurtenissen |
| Batterij: accu op 12% zonder lader | microfoon gaat uit, melding zegt dat JARVIS rust; boven de grens gaat hij weer aan |
| De schermen Apps, ServerDeck, Claude Code, Apparaten, Wachtwoorden, Beveiliging en JARVIS controleren | openen zonder fouten |
| Apps zoeken, tunnel naar een website en een codeeropdracht via een echte SSH-server | geslaagd; het codeerprogramma zelf was een vervanger |
| Spraakherkenning met alleen Nederlandse en Engelse letters, 311 opnames met computerstemmen | Russisch 1 → 0; geen lege uitkomsten |
| Gesprek met echt geluid: ingesproken zin → verstaan (Whisper) → antwoord → uitgesproken door de ingebouwde stem, opgenomen en teruggehoord | geslaagd, alle zinnen |
| Microfoon gaat pas na het spreken weer open en stopt na twee keer stilte | geslaagd |
| “Zet het mediavolume op dertig procent” inspreken terwijl “Hey JARVIS” aanstaat | geslaagd, zonder AI uitgevoerd |
| Spraakherkenning van de telefoon faalt met fout 5: JARVIS neemt het over met de ingebouwde herkenning en voert de ingesproken opdracht uit, zonder server | geslaagd |
| Wekmodel uit de app met dezelfde instellingen: “Hey Jarvis” op drie gevoeligheden, met en zonder ruis | steeds herkend, geen valse meldingen bij andere zinnen; getest op de computer |

### Browser, e-mail en eigen skills (in de emulator, Android 9)

De website, de mail en `pass-cli` waren hier nagemaakt voor de test; de verbinding, de browser en de app waren echt.

- “Stuur een mail naar jan@voorbeeld.nl: ik kom iets later” opent de browser. JARVIS haalt twee logins op die bij de site horen. De eerste is expres fout, de tweede werkt. Een login voor GitHub met een naam die erop lijkt, werd niet gebruikt.
- De site vraagt een code; JARVIS vraagt die aan de gebruiker en vult hem in.
- De mail staat klaar en is op de server nog niet binnen. Pas na de tik op Verzenden kwam hij precies zo aan. Het wachtwoord staat niet in het logboek van Android.
- JARVIS zegt “dat kan ik niet”, maakt zelf een skill, herstelt een fout daarin, neemt hem in gebruik en gebruikt hem bij de volgende vraag. “Stop” haalt hem weer weg. De antwoorden van de AI waren hierbij vast.
- Apps zoeken via SSH als gewone gebruiker vindt websites die alleen op de server zelf bereikbaar zijn.

## Niet aangetoond

- Inloggen en mailen bij de echte Outlook, Yahoo en Proton Mail: die sites waren vanuit de bouwomgeving niet te gebruiken. Ook het invullen door de Proton Pass-app in deze browser is niet getest.

- Op Android: een echte telefoon, een echte stem, een model dat op de telefoon zelf draait (daarvoor is een ARM-telefoon nodig), Android 10 en nieuwer buiten GitHub Actions, en een Mac of Windows-computer via SSH.
- Apps maken via een echt GitHub-account.
- Rekenen op de GPU: daarvoor is een telefoon met een Snapdragon-chip nodig.
- Hoeveel uur batterij het zuiniger luisteren scheelt op een echte telefoon.
- Meekijken met een plaatje (Android 11 of nieuwer).
- Een echte Claude Code, OpenCode, Tailscale, Proton Pass en ServerDeck.

- Een echte menselijke stem, echte microfoon en rumoer. Whisper base maakt in het Nederlands af en toe fouten (“12 K7” in plaats van “twaalf keer zeven”).
- Gratis online modellen achter FreeLLMAPI; daarvoor zijn eigen sleutels nodig.
- Een echte n8n-, Home Assistant- of GitHub-omgeving en een echte Debian-server met Docker.
- Modellen downloaden vanaf Hugging Face; die site was in de bouwomgeving geblokkeerd. Controlegetallen worden bij elke download gecontroleerd.
- Een videokaart, macOS en ARM-computers.
- Skills laten maken door een klein lokaal model. De Skill Factory is met vaste modelantwoorden getest; de kwaliteit hangt van het gekozen model af.
