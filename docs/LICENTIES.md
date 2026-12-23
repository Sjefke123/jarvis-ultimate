# Licenties van onderdelen

De eigen code van JARVIS valt onder de [MIT-licentie](../LICENSE). De installatiebestanden bevatten daarnaast onderdelen van anderen, met hun eigen licentie.

| Onderdeel | Waarvoor | Licentie |
|---|---|---|
| [llama.cpp](https://github.com/ggml-org/llama.cpp) | lokale AI op de telefoon, op de processor en op de Adreno-GPU (OpenCL) | MIT |
| [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) | “Hey JARVIS” en spraak | Apache 2.0 |
| [Whisper base](https://github.com/openai/whisper) | spraakherkenning in de telefoon-app | MIT |
| [Parakeet TDT 0.6B v3](https://huggingface.co/nvidia/parakeet-tdt-0.6b-v3) van NVIDIA | betere spraakherkenning, wordt opgehaald | CC BY 4.0 |
| [jbzip2](https://mvnrepository.com/artifact/org.itadaki/bzip2) | uitpakken daarvan | MIT |
| [Silero VAD](https://github.com/snakers4/silero-vad) | spraak van geluid onderscheiden | MIT |
| [ONNX Runtime](https://github.com/microsoft/onnxruntime) | rekenwerk voor spraak | MIT |
| [eSpeak NG](https://github.com/espeak-ng/espeak-ng), in sherpa-onnx | uitspraak | GPL 3.0 |
| [Piper-stem ronnie](https://github.com/OHF-Voice/voice-datasets) | Nederlandse stem | opnames CC0 |
| [Piper-stem alan](https://github.com/MycroftAI/mimic3-voices) | Engelse stem | zie de bron |
| [QuickJS](https://bellard.org/quickjs/) en [quickjs-wrapper](https://github.com/HarlonWang/quickjs-wrapper) | zandbak voor skills | MIT, wrapper Apache 2.0 |
| [quickjs-emscripten](https://github.com/justjake/quickjs-emscripten) | zandbak op de computer | MIT |
| [OkHttp](https://github.com/square/okhttp), [ZXing](https://github.com/zxing/zxing), Kotlin | netwerk, QR-code, taal | Apache 2.0 |
| [JSch](https://github.com/mwiede/jsch) | SSH op de telefoon | BSD |
| [Bouncy Castle](https://www.bouncycastle.org) | versleuteling voor SSH | MIT-achtig |
| [ssh2](https://github.com/mscdex/ssh2), [ws](https://github.com/websockets/ws), [Preact](https://github.com/preactjs/preact), [Electron](https://github.com/electron/electron) | server, dashboard en desktop | MIT |

eSpeak NG valt onder de GPL. Verspreid je de APK of het spraakpakket verder, dan moet je de broncode erbij beschikbaar houden. Met deze openbare repository en de links hierboven is dat geregeld zolang je naar beide verwijst.

AI-modellen download je zelf in de app. Elk model heeft een eigen licentie van de maker.
