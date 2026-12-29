# Voortgang

Bijgewerkt bij versie 1.1.0. Dit is de plek om het werk weer op te pakken.

## Gemaakt en getest met automatische tests
- Zoeken in apps, apps openen, stappen tellen, "wat kun je".
- Skills: winkel, publiceren na toestemming, controle op geheimen, code bewerken (telefoon en computer).
- ServerDeck verwijderd. SSH is gebleven en de SSH-tests slagen.
- Levels en quests.

## Gemaakt, niet op een echte telefoon geprobeerd
- Stappenteller, inloggen bij plugins met één tik, plugins over MCP (alleen Hugging Face echt verbonden), Home Assistant, onzin van een model herkennen, 3D-bol, nieuwe modellen.

## Sinds 1.0.9
- Gerepareerd op een echte telefoon gemeld: fout 416 (spraakpakket vervangen), fout 503 (motor uitgezet tijdens antwoord), stop tijdens denken, Engels antwoord op een korte Nederlandse vraag.
- Nieuw: zwevend logo (3 s vasthouden stopt alles), Wikipedia-antwoorden, veranderende feiten eerst opzoeken, korte antwoorden, verbindingen zoeken in de openbare MCP-lijst, model verwijderen.
- Model op de telefoon: opwarmen met dezelfde tekst als de vraag, geen klok in de opdracht.

- 1.1.0: knop "Beste AI" op de telefoon (AI op je telefoon) en op de computer (Lokale AI).
- In de Android-emulator met echt internet getest: "wie is Einstein" via Wikipedia, en zoeken op "github" in de openbare MCP-lijst.
- De video youtube.com/shorts/gyMBs77MX2I was niet te openen (geblokkeerd) en is dus niet bekeken. OpenUltron (Apache 2.0) is alleen via de README bekeken; geen code overgenomen.

## Niet gedaan
- Losse gespecialiseerde agenten, "digital twin", voorspellende diagnose, gedistribueerde tracing.
- Camera-, gebaren- en spelherkenning.
- Onderzoek van 1000 GitHub-projecten.
- Ondertekende releases met een eigen releasesleutel: er is nu alleen een testsleutel.
- 8 meldingen in het bouwgereedschap van de computerversie (`desktop/`, alleen ontwikkelafhankelijkheden). Oplossen vraagt een grote versiesprong.
- De test `appsTunnelAndCode` faalde soms; bij de laatste 8 herhalingen niet.

## Verder gaan
1. `npm run typecheck && npm test && npm run test:ui`
2. `scripts/build-apk.sh --slim --test --abis arm64-v8a`
3. Push naar `main`; GitHub Actions test de app in een emulator en bewaart schermafbeeldingen (`android-schermen`).
