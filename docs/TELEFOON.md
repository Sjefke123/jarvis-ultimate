# Telefoon

De Android-app werkt ook zonder computer. Voor antwoorden is één van deze drie genoeg: een gekoppelde computer, een online aanbieder zoals FreeLLMAPI, of een model op de telefoon zelf.

## Eerste keer

1. Kies je taal en hoe je begint.
2. Kies wat JARVIS mag bedienen: **Alles**, **Alles, maar eerst vragen**, **Zelf kiezen** of **Alleen praten**.

Aanpassen kan altijd bij **Meer → Wat mag JARVIS**, per onderdeel: aan, eerst vragen of uit. Is er een computer gekoppeld, dan kies je op hetzelfde scherm wat JARVIS dáár mag. De AI kan deze keuzes zelf niet wijzigen. Gevaarlijke opdrachten vragen altijd, ook als alles aan staat.

## Slim huis en containers

**Meer → Slim huis** koppelt Home Assistant: vul het adres en een langlevende toegangssleutel in (Home Assistant → je naam → Beveiliging). Daarna:

- “Jarvis, doe de lamp in de woonkamer aan.”
- “Zet de verwarming op 20 graden.”
- “Doe alle lampen uit.”

Sloten, alarm en deuren vragen altijd eerst om bevestiging.

Docker-containers op je servers (**Meer → Servers**):

- “Welke containers draaien er?”
- “Herstart container nginx.” JARVIS vraagt eerst of het mag.

## Arena en quests

**Meer → Arena en quests** 

- **Niveaus:** XP voor wat je echt doet. Een hoger niveau opent moeilijkere vragen, sterkere bazen en cadeau-skills.
- **Spelen:** beantwoord zelf vragen, of train een echt model op je telefoon (fouten worden voorbeelden; het modelbestand verandert niet).
- **Vechten:** met een model op je telefoon, tegen bazen of tegen een vriend met een **vechtkaart** die je zelf stuurt. Een kaart is een spelletje, geen bewijs.

## Direct antwoord, Proton en skills

- Groetjes (“Hi”, “hoe gaat het”, “dankjewel”) en kleine sommen beantwoordt de telefoon zelf, meteen en zonder internet.
- **Meer → Wachtwoorden en inloggen** opent Proton Mail, Agenda, Drive en Pass binnen JARVIS. Je logt daar zelf in.
- **Meer → Skills** is de winkel, met onder andere Dobbelen, Rekening delen, Aftellen en Kies voor mij.
- **Arena → Niveaus** laat per AI zien hoeveel skills hij gemaakt heeft en welk niveau dat is.

## App bijwerken

**Meer → App bijwerken** kijkt of er een nieuwe versie is.

- Staat de app bij de releases op GitHub, dan haalt JARVIS hem zelf op. Hij controleert of het echt JARVIS is, en Android vraagt daarna om jouw bevestiging.
- Staat hij daar niet, dan opent de knop de downloadpagina. Kies daar het bestand voor jouw apparaat.
- Voor de maker: het nieuwste versienummer en het adres van de downloadpagina staan in `update.json`. Pas dat bestand aan als de pagina verandert of verloopt; een nieuwe app is daarvoor niet nodig.

## Zegt Android “App not installed”?

1. Kijk of er minstens 1 GB vrij is.
2. Gebruik `JARVIS-…-installeren.apk`. Die is lichter en heeft geen Meekijken. Sommige telefoons houden een app met toegang tot je scherm tegen. Al het andere werkt gewoon.
3. Verwijder je oude JARVIS niet zomaar: dan ben je je gesprekken en instellingen op de telefoon kwijt.

## Zwevende JARVIS

Zet hem aan bij **Meer → Instellingen → Zwevende JARVIS**. Het logo blijft boven je andere apps staan.

- **Eén keer tikken**: JARVIS luistert, geeft hardop antwoord en luistert daarna weer. Zeg je niets meer, dan stopt hij.
- **Twee keer tikken**: ook de balk met de tekst en het toetsenbord.
- **Slepen**: zet hem waar je wilt.
- **Tikken tijdens het antwoord**: onderbreken en iets anders vragen.
- Vraagt JARVIS toestemming, dan antwoord je daar meteen.

De microfoon gaat alleen aan na een tik, of na “Hey JARVIS” als je dat apart hebt aangezet.

## Verstaan

De beste herkenning is **Beter verstaan** (Parakeet, 466 MB). Die haalt JARVIS één keer op via wifi en werkt daarna zonder internet. Hij kan alleen nog Nederlandse en Engelse letters kiezen; Russisch of Grieks kan er dus niet meer uitkomen. Is die er nog niet, dan gebruikt JARVIS met internet de herkenning van je telefoon en zonder internet de ingebouwde (Whisper base). Kiezen kan bij **Meer → Stem en spraak**.

## AI kiezen

Alles staat bij **Meer → AI kiezen**. Tik je in het gesprek bovenaan op JARVIS, dan kan het ook.

| Keuze | Wat het doet |
|---|---|
| Automatisch | Met wifi: online AI. Zonder wifi: het model op je telefoon. Is er een computer gekoppeld, dan gaat die voor |
| Alleen online | Alleen de API's die jij hebt aangezet |
| Alleen op je telefoon | Niets gaat naar internet |

- **Online AI**: zet aan wat JARVIS mag gebruiken: FreeLLMAPI, Google Gemini, Groq, OpenRouter, Cerebras, Mistral, OpenAI, Claude, DeepSeek, Ollama of een eigen adres. Elke dienst heeft een eigen sleutel.
- Doet de eerste het niet, dan neemt JARVIS de volgende. Een dienst die net fout ging, staat even achteraan.
- **Mobiele data**: je telefoon antwoordt eerst. Kan die het niet, dan toch online. Met “Online ook met mobiele data” gaat online altijd voor.
- Wisselen gaat vanzelf als wifi komt of weggaat. Zonder internet heb je wel een model op je telefoon nodig.
- Je kunt ook zeggen: “gebruik lokale AI” of “gebruik de API”.

## Snelheid en offline

Alles staat bij **Meer → Snelheid en offline**. Je kunt het ook zeggen.

| Keuze | Zeg | Wat het doet |
|---|---|---|
| Alles op deze telefoon | “werk offline”, “ga weer online” | Verstaan, denken en praten zonder internet. Is er geen internet, dan gaat dit vanzelf |
| Antwoorden | “wees sneller”, “wees slimmer” | Een kleiner en sneller model, of een groter model met minder fouten |
| Rekenen op | “gebruik gpu”, “gebruik cpu” | De GPU werkt alleen op telefoons met een Snapdragon-chip. Automatisch meet allebei en houdt de snelste. Lukt de GPU niet, dan neemt de CPU het over |

Vanaf 6 GB werkgeheugen is **Gemma 4 E2B** de beste keuze: goed Nederlands en weinig verzinsels. Heel kleine modellen, zoals Qwen3.5 0.8B, maken veel fouten.

## Meekijken met je scherm

JARVIS kijkt **alleen als jij iets vraagt over je scherm**. Vraag je niets, dan kijkt hij niet. Android stuurt hem tussendoor ook niets.

1. Zet het één keer aan bij **Meer → Meekijken met je scherm**. Zegt Android dat het beperkt is? Open dan de app-info, tik op de drie puntjes en kies **Beperkte instellingen toestaan**.
2. Open een andere app en tik op het zwevende logo, of zeg “Hey Jarvis”.
3. Vraag “wat staat er op mijn scherm?”, “wat betekent dit?”, “lees dit voor” of “vertaal dit”.

- Wat JARVIS ziet, wordt niet bewaard.
- Met een AI op de telefoon blijft het op je telefoon. Met online AI gaat de tekst van dat ene scherm naar die aanbieder.
- Een plaatje bekijken kan alleen met online AI en vanaf Android 11.
- Wachtwoordvelden, wachtwoord-apps en bekende bank-apps leest JARVIS nooit.
- Tekst op een scherm kan JARVIS geen opdrachten laten uitvoeren.

## Batterij

Luisteren naar “Jarvis” kost de meeste stroom. Kies bij **Meer → Snelheid en offline → Wanneer luisteren**:

| Keuze | Wanneer JARVIS luistert |
|---|---|
| Slim (standaard) | scherm aan, aan de lader, en 10 minuten nadat het scherm uitgaat |
| Alleen met het scherm aan | spaart het meest |
| Altijd | ook uren in je zak; kost de meeste batterij |

Onder 15% en bij batterijbesparing stopt het luisteren vanzelf, behalve bij **Altijd** (daar pas onder 5%).

## Geen onzin en geen oude praat

- Na 10 minuten stilte begint een gesproken gesprek opnieuw. JARVIS komt dan niet terug op iets ouds.
- Zegt een model dat het iets gedaan heeft terwijl er niets gebeurd is, dan houdt de app die zin tegen.
- Weer, nieuws en uitslagen zoekt JARVIS op. Zonder internet zegt hij dat hij het niet kan nakijken.
- Antwoorden komen alleen in het Nederlands of Engels, behalve als je om een vertaling vraagt.

Een model kan nog steeds fouten maken over gewone feiten. Controleer belangrijke dingen.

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

## Apps op je servers

**Meer → Apps** zoekt via SSH wat er op je servers draait (Docker, diensten, websites) en zet het op één plek. Een adres komt er pas in als het echt antwoord gaf. Is een app alleen op de server zelf bereikbaar, dan opent JARVIS hem via een beveiligde SSH-tunnel. Starten, stoppen en herstarten vraagt toestemming.

Heb je **ServerDeck**, dan neem je je servers en apps over met een export of QR-code.

## Claude Code en OpenCode

Zeg bijvoorbeeld: “laat Claude Code in project webshop de titel groter maken”. Het programma moet op je computer staan en daar zijn ingelogd. JARVIS bewaart eerst hoe het project was, volgt het werk, en toont wat er echt veranderde. Terugzetten kan.

## Tailscale

**Meer → Mijn apparaten** toont de apparaten in je netwerk. De lijst komt van een computer met Tailscale die je bij Servers hebt toegevoegd. JARVIS verandert geen toegangsregels.

## Wachtwoorden en inloggen

JARVIS werkt samen met Proton Pass. Zeg “log in bij …” of “maak een account bij …”. Bij een nieuw account maakt JARVIS een sterk wachtwoord en vraagt jou om elke stap goed te keuren. JARVIS bewaart geen wachtwoorden van websites en vraagt nooit om je Proton-hoofdwachtwoord. Opslaan in Proton gaat via de Proton-app, of via het officiële `pass-cli` op je eigen computer.

## Browser en e-mail

JARVIS heeft een eigen browser: **Meer → Browser**. Of zeg het gewoon:

- "Log in bij GitHub."
- "Stuur een mail naar Jan: ik kom iets later."

Zo gaat het:

1. JARVIS opent de site.
2. Moet je inloggen? Dan zoekt hij in jouw Proton Pass (via je eigen computer). Hij probeert alleen logins van díe site, hoogstens drie.
3. Werkt het niet, of staat er niets in? Dan zegt hij dat. Je typt het zelf, of kiest **Stuur een code naar mij** of **Wachtwoord vergeten**.
4. Vraagt de site een code? Die typ je in JARVIS.
5. Bij een e-mail zie je aan wie en wat. Hij gaat pas weg als jij op **Verzenden** tikt.

Je blijft ingelogd in deze browser. In het menu zie je wat JARVIS verstuurde, en wis je alles.

Goed om te weten: Google staat inloggen in een browser binnen een app niet toe. Kies bij e-mail daarom **Gmail**: dan staat je bericht klaar in de Gmail-app.

## Skills die JARVIS zelf maakt

Kan JARVIS een opdracht niet doen, dan maakt hij er zelf een skill voor. Hij vraagt niets, hij zegt het alleen. Wil je hem niet? Zeg "stop", "nee" of "klaar".

Alleen onschuldige skills gaan er vanzelf in. Wil een skill bij je contacten, geheugen, thuisnetwerk of een geheime sleutel, dan vraagt JARVIS het eerst. Uitzetten: **Meer → Skills → Zelf skills maken**. Het werkt niet bij minder dan 30% batterij, en hoogstens zes keer per dag.

## Apps en plugins maken

1. Koppel GitHub bij **Meer → GitHub** met een eigen sleutel.
2. Beschrijf bij **Meer → Apps maken** wat je wilt.
3. Bekijk de bestanden en geef toestemming. JARVIS maakt een privé-repository, laat GitHub bouwen en herstelt fouten.

“Gelukt” verschijnt alleen als GitHub precies deze versie met succes heeft gebouwd. Zelfgemaakte Android-apps worden ondertekend met een sleutel op je telefoon. Raak je die telefoon kwijt, dan moet je zo'n app eerst verwijderen voordat een nieuwe versie past.

## Lokale modellen

**Meer → AI-modellen** toont wat op jouw telefoon past, de snelste bovenaan. Hoe snel JARVIS antwoordt kies je bij Snelheid en offline. De batterijgrenzen stel je daar in. Android-batterijbesparing laat JARVIS een kleiner model gebruiken en zet lokale AI pas uit onder je eigen ondergrens.

## Zoeken, apps openen en stappen

Dit werkt zonder AI:

| Zeg | Wat er gebeurt |
|---|---|
| “Open YouTube en zoek toastgamers” | YouTube opent met de zoekopdracht |
| “Zoek pizzeria op Maps”, “Speel Snelle op Spotify” | Hetzelfde in Maps of Spotify |
| “Google het weer in Breda” | Google met de zoekvraag |
| “Open WhatsApp” (of een andere app) | De app opent |
| “Hoeveel stappen heb ik gelopen?” | Het aantal van vandaag |

De stappen komen uit Health Connect of de stappenteller van de telefoon. JARVIS vraagt eerst toestemming. Zonder Health Connect telt hij vanaf het eerste moment dat hij mag kijken.
