# Audit vooraf

Wat er vóór de bouw is bekeken en welke keuzes daaruit volgden.

## Bouwomgeving

| | |
|---|---|
| Systeem | Ubuntu 24.04, 4 processorkernen, 15 GB geheugen, geen videokaart, geen KVM |
| Aanwezig | Node.js 22.24, Java 21, Gradle 8.14, Python 3.13, Chromium |
| Niet bereikbaar | Downloadserver van de Android-SDK, Hugging Face, Ollama-register |
| Niet aanwezig | Een eigen computer, telefoon of server van de gebruiker, en een draaiende n8n of Home Assistant |

Gevolg: koppelingen met eigen apparaten en diensten zijn gebouwd volgens hun officiële API, maar kunnen pas bij de gebruiker met de echte dienst worden gecontroleerd. [Testen](TESTEN.md) zegt per onderdeel wat wel en niet is aangetoond.

## Bestaande onderdelen

| Onderzocht | Besluit |
|---|---|
| FreeLLMAPI | Belangrijkste online koppeling: OpenAI-compatibel, met eigen automatische modelkeuze (`auto`, `auto:fast`, `auto:smart`, …) |
| Eerder serverbeheerproject | Aanpak overgenomen: beheer via SSH zonder programma op de server, en dezelfde zwart-groene stijl |
| Eerder Android-project met lokale AI | Aanpak overgenomen: llama.cpp als meegeleverd proces in de app |
| llama.cpp | Officiële builds voor computer en Android, vastgezet op één versie met controlegetal |
| sherpa-onnx | Offline wekwoord, spraakherkenning en stem |

Bestaande projecten zijn alleen gelezen en niet gewijzigd.

## Risico's en maatregelen

| Risico | Maatregel |
|---|---|
| AI voert iets schadelijks uit | Permissies per actie, vaste weigering van vernietigende opdrachten, back-up vóór wijziging |
| Onveilige skill | Zandbak, scan, tests, controlegetal, akkoord |
| Instructies verstopt in webpagina's | Externe inhoud wordt als gegevens gemarkeerd; acties vragen toestemming |
| Gelekte sleutels | Versleutelde kluis, sleutels verborgen in logboeken |
| Mislukte update | Back-up, zelftest in aparte map, proefperiode met automatisch terugdraaien |
| Te weinig geheugen of accu | Modelkeuze op gemeten hardware en accustand, modellen na gebruik uit het geheugen |

## Back-upplan

Dagelijks een versleutelde back-up, extra vóór elke update, en op verzoek één met wachtwoord voor een andere computer. Zie [Herstel](HERSTEL.md).
