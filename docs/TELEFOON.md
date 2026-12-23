# Telefoon

De Android-app werkt ook zonder computer. Voor antwoorden is één van deze drie genoeg: een gekoppelde computer, een online aanbieder zoals FreeLLMAPI, of een model op de telefoon zelf.

## Eerste keer

1. Kies je taal en hoe je begint.
2. Kies wat JARVIS mag bedienen: **Alles**, **Alles, maar eerst vragen**, **Zelf kiezen** of **Alleen praten**.

Aanpassen kan altijd bij **Meer → Wat mag JARVIS**, per onderdeel: aan, eerst vragen of uit. Is er een computer gekoppeld, dan kies je op hetzelfde scherm wat JARVIS dáár mag. De AI kan deze keuzes zelf niet wijzigen. Gevaarlijke opdrachten vragen altijd, ook als alles aan staat.

## Zwevende JARVIS

Zet hem aan bij **Meer → Instellingen → Zwevende JARVIS**. Het logo blijft boven je andere apps staan.

- **Eén keer tikken**: JARVIS luistert, geeft hardop antwoord en luistert daarna weer. Zeg je niets meer, dan stopt hij.
- **Twee keer tikken**: ook de balk met de tekst en het toetsenbord.
- **Slepen**: zet hem waar je wilt.
- **Tikken tijdens het antwoord**: onderbreken en iets anders vragen.
- Vraagt JARVIS toestemming, dan antwoord je daar meteen.

De microfoon gaat alleen aan na een tik, of na “Hey JARVIS” als je dat apart hebt aangezet.

## Verstaan

JARVIS gebruikt de spraakherkenning van je telefoon. Ontbreekt die of werkt hij niet, dan neemt de ingebouwde herkenning het vanzelf over. Die werkt zonder internet, hoort zelf of je Nederlands of Engels praat, en je geluid verlaat de telefoon niet. Kiezen kan bij **Meer → Stem en spraak → Spraakherkenning**.

## Wat kan zonder computer

| | |
|---|---|
| Bedienen | timers (“1 uur en een kwartier”), wekker (“half 8”, “10 over 7”), zaklamp, apps, muziek, routes |
| Instellingen | helderheid, schermtijd, rotatie, volumes, stil en niet storen, taal en stem van JARVIS. Voor wifi, bluetooth en vliegtuigstand opent JARVIS het juiste scherm; Android laat apps die niet zelf omzetten |
| Contact en agenda | nummers opzoeken, sms, WhatsApp, e-mail en afspraken klaarzetten. Verzenden, bellen en opslaan doe je zelf |
| Internet en bestanden | zoeken, pagina's lezen, bestanden in een map die jij kiest |
| Skills | gebruiken, importeren, en nieuwe laten maken en testen op de telefoon |
| Apps maken | apps, Minecraft-plugins, websites en programma's, gebouwd via je eigen GitHub |
| Computers en servers | via SSH, zie hieronder |
| Automatiseringen | vaste tijden, opladen, lage batterij, wifi |

## Computer besturen via SSH

1. Zet SSH aan op de computer. De app legt dat uit voor Linux, Mac en Windows.
2. Voeg hem toe bij **Servers** en vergelijk de vingerafdruk.
3. Zet zo nodig **Volledige toegang (root)** aan. JARVIS controleert of root echt werkt.

Lezen gaat direct. Wijzigen vraagt toestemming, tenzij je “Computers en servers via SSH” op **Aan** zet. Gevaarlijke opdrachten vragen elke keer en vernietigende opdrachten worden altijd geweigerd. Alles staat in het logboek. **Alle toegang uitzetten** stopt alles meteen.

## Apps en plugins maken

1. Koppel GitHub bij **Meer → GitHub** met een eigen sleutel.
2. Beschrijf bij **Meer → Apps maken** wat je wilt.
3. Bekijk de bestanden en geef toestemming. JARVIS maakt een privé-repository, laat GitHub bouwen en herstelt fouten.

“Gelukt” verschijnt alleen als GitHub precies deze versie met succes heeft gebouwd. Zelfgemaakte Android-apps worden ondertekend met een sleutel op je telefoon. Raak je die telefoon kwijt, dan moet je zo'n app eerst verwijderen voordat een nieuwe versie past.

## Lokale modellen

**Meer → AI-modellen** toont wat op jouw telefoon past, de snelste bovenaan. De batterijgrenzen stel je daar in. Android-batterijbesparing laat JARVIS een kleiner model gebruiken en zet lokale AI pas uit onder je eigen ondergrens.
