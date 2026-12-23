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

<!-- UITSLAGEN: aantallen en datum invullen na de laatste volledige testronde -->

## Niet aangetoond

<!-- NIET-AANGETOOND: aanvullen na de laatste volledige testronde -->
