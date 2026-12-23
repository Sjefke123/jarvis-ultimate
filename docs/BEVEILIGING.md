# Beveiliging

## Toestemming

Elke actie valt onder een permissie met een risico en een standaard: **toestaan**, **vragen** of **weigeren**. Lezen mag meestal direct; wijzigen, verwijderen, installeren en opdrachten uitvoeren vraagt om je akkoord. Je kunt één keer, voor deze taak of altijd toestaan.

Voor de gevaarlijkste acties bestaat “altijd toestaan” niet: gevaarlijke terminalopdrachten, systeeminstellingen, bestanden verwijderen of buiten de toegestane mappen, programma's of skills installeren, serveropdrachten en serverupdates, en instellingen van JARVIS zelf. Vernietigende opdrachten zoals het wissen van een hele schijf worden geweigerd, ook met toestemming.

Bij de eerste start kies je per onderdeel **aan**, **eerst vragen** of **uit**. Ook met alles aan blijven de gevaarlijkste acties om je akkoord vragen.

JARVIS kan zijn eigen beveiliging of code niet zelf aanpassen. Verbeteringen zijn voorstellen die jij goedkeurt.

## Skills in een zandbak

Skillcode draait in een aparte QuickJS-omgeving met een grens op tijd en geheugen, zonder toegang tot Node, bestanden of internet. Alles loopt via een doorgeefluik dat bij elke aanroep de permissies en de lijst met toegestane hosts controleert. Voor installatie volgen een controle op verdachte code, een controlegetal, een testrun en jouw akkoord. Geheimen zie je in skillcode alleen als `{{secret:naam}}`; de waarde wordt pas bij het versturen ingevuld, en alleen voor de hosts die erbij horen.

## Kluis

API-sleutels, SSH-sleutels en wachtwoorden staan versleuteld (AES-256-GCM) in de database. De hoofdsleutel staat

- bij de desktop-app in de sleutelopslag van het systeem (Windows DPAPI, of de sleutelbos op Linux);
- anders in `vault.key` in de gegevensmap, alleen leesbaar voor de eigen gebruiker. Wie die gebruiker of root is, kan erbij.

De API geeft geheimen nooit terug, alleen naam en datum. Logboeken verbergen herkende sleutels.

## Netwerk en aanmelden

- Standaard luistert JARVIS alleen op `127.0.0.1`. In je netwerk en op afstand gaat alles via HTTPS met een eigen certificaat waarvan apparaten de vingerafdruk controleren.
- Onversleuteld HTTP werkt alleen op de computer zelf en via Tailscale, tenzij je dat bewust aanpast.
- Aanmeldpogingen worden vertraagd en begrensd. Elk apparaat heeft een eigen sessie die je kunt intrekken.
- Webpagina's en antwoorden van koppelingen gelden als gegevens, niet als opdrachten. Skills en tools komen niet zomaar in je eigen netwerk.
- De desktop-app toont alleen JARVIS zelf; andere adressen openen in je gewone browser en de pagina heeft geen toegang tot het systeem.

## Auditlogboek

Elke gevoelige actie krijgt een regel die met een controlegetal aan de vorige vastzit. Een latere wijziging valt daardoor op bij de controle (**Beveiliging** of `jarvis doctor`). Iemand met volledige toegang tot de computer kan het hele logboek vervangen.

## Microfoon

Het wekwoord staat standaard uit en werkt pas na aparte toestemming. Herkenning van “Hey JARVIS” gebeurt op je eigen computer.

## Scherm van de telefoon

Meekijken staat uit tot je het zelf in Android aanzet. De dienst is op geen enkele schermgebeurtenis geabonneerd en leest alleen na een vraag over het scherm. Wachtwoordvelden, wachtwoord-apps en bekende bank-apps worden overgeslagen. Schermtekst wordt niet opgeslagen, en de AI heeft tijdens zo'n vraag geen gereedschap, zodat tekst op een scherm niets kan uitvoeren. Je computer krijgt geen schermtekst.

## Wat verlaat je computer?

Alleen wat je aan een online aanbieder vraagt, wat een skill of tool met jouw permissie ophaalt, controles op nieuwe versies en de marktplaats, en bekende lekken van softwareonderdelen (naam en versie, via osv.dev). Met **Alleen lokaal** gaan er geen vragen naar online AI. Er zit geen telemetrie in.

## Een lek melden

Gebruik op GitHub **Security → Report a vulnerability** en zet geen gevoelige details in een openbaar issue.
