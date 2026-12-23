# Gebruik

## Eerste keer

1. Open JARVIS en kies een wachtwoord van minstens tien tekens.
2. Kies wat JARVIS mag bedienen: alles, alles na vragen, zelf kiezen of alleen praten. Aanpassen kan bij **Beveiliging**.
3. Voeg bij **Modellen** AI toe:
   - **FreeLLMAPI**: adres `http://localhost:3001/v1` en je `freellmapi-…`-sleutel. Bundelt gratis aanbieders.
   - een andere OpenAI-compatibele dienst, met adres en sleutel;
   - **Ollama** of **LM Studio** als die al draait;
   - een **lokaal model**: JARVIS toont wat op je computer past, de snelste bovenaan, en downloadt het voor je.
4. Stel een vraag.

Bij elk antwoord staat welk model het gaf en of dat lokaal of online was.

## Voorbeelden

| Je zegt | Wat er gebeurt |
|---|---|
| “Wat is 15% van 240?” | Direct antwoord, zonder AI |
| “Weer in Utrecht” | Skill Weer |
| “Onthoud dat ik op dinsdag thuiswerk” | Opgeslagen in het geheugen |
| “Zoek grote bestanden in Downloads” | File Manager zoekt; verwijderen vraagt eerst toestemming |
| “Controleer elke ochtend om 8 uur mijn server” | Nieuwe automatisering, na je akkoord |
| “Bouw een Minecraft-plugin met /home” | Projectbouwer schrijft, bouwt en test |
| “Maak een skill die …” | Skill Factory |

## Modellen per bot

Elke agent kiest standaard zelf het beste model dat snel genoeg is: klein voor eenvoudige taken, sterker voor code en redeneren. Bij **Modellen** kun je per bot kiezen voor snel, slim, lokaal, online of één vast model. In de stand **Alleen lokaal** gaat er geen vraag naar een online model.

## Geheugen en leren

Bij **Geheugen** zie, wijzig en wis je alles wat JARVIS onthoudt. Bij **Leren** staan voorstellen, terugkerende fouten en geleerde werkwijzen. Voorstellen worden pas actief als jij ze accepteert. Automatisch onthouden kun je uitzetten.

## Automatiseringen

Start op een tijd (“elke werkdag om 7:30”), een gebeurtenis, een nieuw bestand in een map, een zin of een webhook. Acties die normaal om toestemming vragen, keur je één keer goed bij het opslaan; elke andere actie wordt tijdens het draaien alsnog gevraagd of overgeslagen.

Met de n8n-koppeling bekijk en start je bestaande workflows. JARVIS wijzigt of vervangt ze niet.

## Servers

Voeg bij **Servers** een Debian- of Ubuntu-server toe via SSH. Controleer bij de eerste verbinding de vingerafdruk. Een sleutel is veiliger dan een wachtwoord; beide worden versleuteld bewaard. Op de server hoeft niets te worden geïnstalleerd. Herstarten en bijwerken vraagt altijd om toestemming.

## Spraak

- **Drukken en praten**: houd de microfoonknop vast.
- **Handsfree**: JARVIS luistert na elk antwoord verder. Praat erdoorheen om te onderbreken.
- **Hey JARVIS**: zet het wekwoord aan bij **Spraak** en geef toestemming voor de microfoon.

Voor gebruik zonder internet download je bij **Spraak** een pakket voor herkenning en een stem. Zonder pakket gebruikt JARVIS een online aanbieder met spraak of de stem van je browser.

## Desktop-app

`Ctrl+Alt+J` opent JARVIS vanuit elk programma. Sluiten verbergt het venster; afsluiten doe je via het systeemvak. Daar zet je ook automatisch meestarten aan. Op Linux met Wayland kan het bureaublad globale sneltoetsen of vensterbediening blokkeren.

## Opdrachtregel

```
jarvis doctor             controleren
jarvis pair               koppelcode voor telefoon of computer
jarvis backup [bestand]   back-up maken
jarvis update             bijwerken
jarvis help               alle opdrachten
```
