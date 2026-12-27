# Voortgang

Bijgewerkt bij versie 1.0.9. Dit is de plek om het werk weer op te pakken.

## Gemaakt en getest met automatische tests
- Zoeken in apps, apps openen, stappen tellen, "wat kun je".
- Skills: winkel, publiceren na toestemming, controle op geheimen, code bewerken (telefoon en computer).
- ServerDeck verwijderd. SSH is gebleven en de SSH-tests slagen.
- Levels en quests.

## Gemaakt, niet op een echte telefoon geprobeerd
- Stappenteller, inloggen bij plugins met één tik, plugins over MCP (alleen Hugging Face echt verbonden), Home Assistant, onzin van een model herkennen, 3D-bol, nieuwe modellen.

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
