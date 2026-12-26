# JARVIS Ultimate

Een persoonlijke AI-assistent die op je eigen computer of server draait, met één geheugen, één set skills en één beveiliging voor desktop, browser en Android.

- **Werkt met of zonder lokaal model.** FreeLLMAPI, elke OpenAI-compatibele dienst, Ollama, LM Studio en llama.cpp. JARVIS kiest per taak het beste model dat snel genoeg is, schakelt bij storing over en laat altijd zien of een antwoord lokaal of online is gemaakt.
- **14 agents** met elk hun eigen taak, tools en modelkeuze.
- **Skill Factory**: beschrijf wat je mist; JARVIS ontwerpt, schrijft, test en scant de skill in een zandbak en installeert pas na je akkoord.
- **Leert** van voorkeuren, geslaagde werkwijzen en terugkerende fouten. Alles is in te zien, te wijzigen en te wissen.
- **Automatisering, serverbeheer via SSH, projectbouwer, computerbediening en spraak** (“Hey JARVIS”, Nederlands en Engels, ook offline).
- **Vraagt eerst**: riskante acties hebben altijd toestemming nodig en komen in een controleerbaar logboek.

## Downloaden

**[Downloads](https://github.com/Sjefke123/jarvis-ultimate/releases)** – zonder inloggen en de link verloopt niet. Kies voor Android het bestand dat op `.apk` eindigt.

## Snel beginnen

**Linux** (Debian, Ubuntu; x64 en arm64):

```bash
curl -fsSLO https://github.com/Sjefke123/jarvis-ultimate/releases/latest/download/install.sh && sh install.sh
```

**Windows**: download `JARVIS-…-win-x64.exe` bij [Releases](https://github.com/Sjefke123/jarvis-ultimate/releases/latest). Er is ook een desktop-app voor Linux (`.AppImage`, `.deb`).

**Android** (9 of nieuwer): download `JARVIS-…-android.apk` op dezelfde pagina.

Open daarna `http://127.0.0.1:7700`, kies een wachtwoord en voeg bij **Modellen** een aanbieder of lokaal model toe. Draait FreeLLMAPI, Ollama, LM Studio of llama.cpp al, dan vindt JARVIS dat zelf.

## Documentatie

| | |
|---|---|
| [Installatie](docs/INSTALLATIE.md) | Alle systemen, telefoon koppelen, bijwerken, verwijderen |
| [Gebruik](docs/GEBRUIK.md) | Wat kan ik vragen, modellen, automatiseringen, servers, spraak |
| [Telefoon](docs/TELEFOON.md) | Zonder computer, zwevende JARVIS, SSH, apps maken |
| [Skills](docs/SKILLS.md) | Skills maken, testen, delen |
| [Beveiliging](docs/BEVEILIGING.md) | Toestemmingen, zandbak, kluis, netwerk |
| [Herstel](docs/HERSTEL.md) | Back-ups, terugzetten, problemen oplossen |
| [Architectuur](docs/ARCHITECTUUR.md) | Hoe het in elkaar zit |
| [API](docs/API.md) | Eén API voor alle apps |
| [Testen](docs/TESTEN.md) | Wat is getest en wat niet |
| [Licenties](docs/LICENTIES.md) | Onderdelen van anderen |
| [Audit](docs/AUDIT.md) | Uitgangspunten en keuzes vooraf |

## Zelf bouwen

Nodig: Node.js 22.18 of nieuwer.

```bash
npm ci && npm run build && npm start
```

Testen: `npm test`. Installatiepakket: `npm run package`.

## Licentie

[MIT](LICENSE)
