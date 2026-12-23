# Herstel

## Back-ups

JARVIS maakt dagelijks een versleutelde back-up in `backups/` in de gegevensmap, leest die meteen terug en bewaart de laatste veertien. Deze back-ups zijn vergrendeld met de sleutel van **deze** installatie.

Maak voor een nieuwe computer of een kapotte schijf ook een back-up met wachtwoord en bewaar die ergens anders:

```bash
jarvis backup jarvis-kopie.jbak
```

Lokale modellen, stempakketten en je eigen bestanden zitten niet in de back-up.

## Terugzetten

In het dashboard bij **Onderhoud**, of met JARVIS uitgeschakeld:

```bash
jarvis restore jarvis-kopie.jbak
```

De huidige gegevens worden niet gewist maar verplaatst naar een map `voor-herstel-…` in de gegevensmap.

## Problemen oplossen

| Probleem | Oplossing |
|---|---|
| Wachtwoord vergeten | Stop JARVIS en voer `jarvis reset-password` uit. Alle apparaten worden uitgelogd |
| Iets werkt niet | `jarvis doctor` controleert database, kluis, logboek, opslag, AI, skills, servers en back-ups |
| Nieuwe versie werkt niet goed | `jarvis rollback` en daarna opnieuw starten. Bij een crash direct na het bijwerken gebeurt dit vanzelf |
| “De kluissleutel ontbreekt” | Zet `vault.key` terug, of een back-up met wachtwoord |
| Desktop-app kan de sleutel niet openen | Ontgrendel je sleutelbos of meld je opnieuw aan bij het systeem |
| Poort 7700 is bezet | Start met `--port`, of pas het aan bij Instellingen → Netwerk |
| Telefoon kan niet verbinden | Zelfde netwerk of VPN? Staat het netwerkadres op `0.0.0.0`? Na een nieuw certificaat opnieuw koppelen |

Als systeemdienst zet je `sudo` voor `jarvis`-opdrachten; het programma schakelt dan zelf naar de gebruiker `jarvis`.

Logboeken: **Logboek** in het dashboard, `logs/` in de gegevensmap, `journalctl -u jarvis` (systeem), `journalctl --user -u jarvis` (gebruiker) en `launcher.log` in de programmamap.

## Helemaal opnieuw

`install.sh --uninstall` verwijdert alleen het programma. De gegevensmap verwijder je zelf als je zeker weet dat je niets meer nodig hebt.
