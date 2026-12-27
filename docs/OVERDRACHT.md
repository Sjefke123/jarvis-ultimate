# Opdracht voor een nieuwe sessie

Kopieer alles hieronder en plak het in de nieuwe sessie.

---

Werk verder aan JARVIS in de repository `Sjefke123/jarvis-ultimate`. Doe alles zelf.

**Over mij**
- Ik schrijf Nederlands met typfouten en heb dyslexie. Antwoord in het Nederlands, in korte, simpele zinnen.
- Upload klaar werk altijd meteen naar GitHub en stuur mij de APK in de chat.
- Zeg eerlijk wat niet getest is of niet kan.

**Waar de code staat**
- Begin op de tak `claude/1.0.7-wip` (daar staat het nieuwste werk, versie 1.0.7). `main` is versie 1.0.6 plus de nieuwe downloadlink.
- Is 1.0.7 goed (bouwt en tests slagen), zet hem dan op `main`.
- Android: `android/`, computer: `core/`, `dashboard/`, `desktop/`.
- APK bouwen: `scripts/build-apk.sh --slim --test --abis arm64-v8a --out release/JARVIS-<versie>-installeren.apk`
- Tests computer: `npm run typecheck` en `npm test`.
- De test `appsTunnelAndCode` in `ServerTest.kt` faalt soms door tijd (computer te druk). Maak hem betrouwbaar.

**Al gedaan in 1.0.7, nog niet op mijn telefoon**
“Mijn AI” is weg. Groetjes en kleine sommen direct. Gewone vragen sneller (ook op de computer). Skills maken korter. Nieuwe skills: Dobbelen, Rekening delen, Aftellen, Kies voor mij. Proton in de app. Tekstbestanden sturen.

**Nog te doen (dit heb ik gevraagd)**
1. Bouw 1.0.7 en stuur mij de APK.
2. Het model op de telefoon (LFM2.5 1.2B) geeft onzin op “Hi” (“integrated Sets namke …”) of “I could not make a proper answer”. Repareer dit. Kies voor Nederlands een beter model en controleer de instellingen.
3. “Open YouTube en zoek toastgamers” opent alleen YouTube. Zoeken in YouTube, Google, Maps en Spotify moet direct werken, zonder AI. “Open …” moet elke app op mijn telefoon openen. Doe wat ik zeg, maar vraag eerst bij versturen, betalen, verwijderen en installeren.
4. “Hoeveel stappen heb ik gelopen” moet werken. Een skill kan dat niet: voeg een echte telefoonfunctie toe (stappensensor of Health Connect, met toestemming).
5. Als JARVIS zegt dat hij iets niet kan, maakt hij zelf een skill. Skills maken mag niet steeds mislukken en moet snel zijn. Kan iets echt niet, zeg dat dan vriendelijk in plaats van een rode fout.
6. Een duidelijke skillwinkel in de app, waar skills staan die ik kan installeren, en waar ik mijn eigen skills kan publiceren (ik keur dat eerst goed, nooit met geheimen erin).
7. Levels en quests moeten goed werken, ook niveaus voor de AI's die skills maken.
8. Alles snel (liefst binnen 1 seconde) en zuinig met batterij, geheugen en processor.
9. Downloaden moet zonder inloggen kunnen.

**Let op**
- De Smash-link is verlopen. De downloadpagina is nu https://github.com/Sjefke123/jarvis-ultimate/releases. Er is nog geen release: die moet ik zelf maken (een tag pushen werd geweigerd).
- De ondertekensleutel van de APK zit niet in de repository. Vraag mij om de sleutel. Zonder die sleutel kan een nieuwe APK niet over de oude heen.
- Zet nooit wachtwoorden of sleutels in de repository (die is openbaar).
- Bouw echte functies, geen nepknoppen. Verwijder niets dat werkt zonder dat ik het vraag.
