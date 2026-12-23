# Installatie

## Welke variant?

| Variant | Voor wie |
|---|---|
| Desktop-app (Windows, Linux) | Je wilt een gewoon programma met venster, systeemvakpictogram en sneltoets |
| `install.sh` / `install.ps1` | Server, of een computer waarop JARVIS altijd op de achtergrond draait |
| Android-app | Telefoon; gekoppeld aan je computer of zelfstandig met een eigen aanbieder |

Vindt de desktop-app al een JARVIS op poort 7700, dan opent hij die in plaats van een tweede te starten.

## Linux

```bash
sh install.sh              # voor jezelf, zonder root
sudo sh install.sh --lan   # als systeemdienst, bereikbaar voor je telefoon
```

| Optie | Betekenis |
|---|---|
| `--user` / `--system` | Voor jezelf, of als dienst met een eigen gebruiker `jarvis` |
| `--lan` | Bereikbaar in je eigen netwerk (alleen versleuteld) |
| `--port`, `--prefix`, `--data` | Andere poort of mappen |
| `--from <map>` | Installeren uit een gedownloade release, zonder internet als Node.js al aanwezig is |
| `--no-service` | Geen systemd-dienst |
| `--uninstall` | Programma verwijderen; **je gegevens blijven staan** |

Het script controleert de SHA-256 van elk pakket, haalt zo nodig een eigen Node.js op en voert een zelftest uit vóór er iets verandert. Als systeemdienst kan JARVIS niet bij de thuismappen van gebruikers; kies voor bediening van je eigen computer dus `--user` of de desktop-app.

Komt de eerste aanmelding van een ander apparaat, dan vraagt JARVIS om de installatiecode uit het logboek: `sudo journalctl -u jarvis`.

## Windows

De desktop-app installeer je met de `.exe`. Het programma is niet ondertekend met een betaald certificaat; Windows kan daarom een SmartScreen-waarschuwing tonen. Vergelijk het bestand met `SHA256SUMS` bij de release:

```powershell
Get-FileHash .\JARVIS-1.0.0-win-x64.exe
```

Zonder venster, startend bij het aanmelden:

```powershell
powershell -ExecutionPolicy Bypass -File install.ps1 -Lan
```

`-Lan` maakt JARVIS bereikbaar in je netwerk. De Windows-firewall kan daarvoor om toestemming vragen. Verwijderen: `install.ps1 -Uninstall`.

## Android koppelen

1. Installeer de APK en sta installeren uit deze bron toe.
2. Zet op de computer bij **Instellingen → Netwerk** het adres op `0.0.0.0` (of installeer met `--lan`) en start opnieuw.
3. Kies op de computer **Apparaat koppelen** en scan de QR-code, of typ het adres en de code van acht cijfers.

De telefoon onthoudt de vingerafdruk van het certificaat en weigert elk ander apparaat dat zich voordoet als jouw JARVIS. Buitenshuis: gebruik Tailscale of een andere VPN. Zet de poort niet rechtstreeks open naar internet.

## Mappen

| | Programma | Gegevens |
|---|---|---|
| Linux, `--user` | `~/.local/share/jarvis-app` | `~/.local/share/jarvis` |
| Linux, `--system` | `/opt/jarvis` | `/var/lib/jarvis` |
| Windows, script | `%LOCALAPPDATA%\Programs\JARVIS-Core` | `%LOCALAPPDATA%\Jarvis` |
| Desktop-app | gekozen bij installatie | dezelfde gegevensmap als hierboven voor jezelf |

## Bijwerken

Een installatie met `install.sh` of `install.ps1` werkt zichzelf bij via **Onderhoud → Bijwerken** of `jarvis update`. JARVIS maakt een back-up, controleert het pakket, test de nieuwe versie met een kopie van je gegevens in een aparte map en schakelt pas dan over. Crasht de nieuwe versie bij de start, dan komt de vorige vanzelf terug. Handmatig terug: `jarvis rollback`.

De desktop-app en de Android-app werk je bij door de nieuwe versie eroverheen te installeren.
