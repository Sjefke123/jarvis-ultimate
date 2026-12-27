#!/usr/bin/env bash
# Builds the Android app without the Android SDK or Google's Maven: Kotlin from GitHub, the Android 15 framework from
# Maven Central, R8 from its public bucket and aapt2/zipalign/apksigner from the system (apt install aapt zipalign apksigner llvm).
# Usage: scripts/build-apk.sh [--abis "arm64-v8a x86_64"] [--out file.apk] [--natives-only] [--test] [--slim]
# --slim leaves out the accessibility service (Look at your screen), for phones that refuse to install an app that has one, and packs only the chosen ABIs.
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"; A="${ROOT:?}/android"; APP="${A:?}/app"; W="${A:?}/build/offline"; TOOLS="${JARVIS_APK_TOOLS:-$A/build/tools}"; ABIS="arm64-v8a x86_64"; NATIVES=0; TEST=0; SLIM=0; OUT=""
while [ $# -gt 0 ]; do case "$1" in --abis) ABIS="$2"; shift 2;; --out) OUT="$(realpath -m "$2")"; shift 2;; --natives-only) NATIVES=1; shift;; --test) TEST=1; shift;; --slim) SLIM=1; shift;; *) echo "Onbekende optie: $1" >&2; exit 2;; esac; done
VERSION="$(sed -n 's/.*versionName = "\([^"]*\)".*/\1/p' "$APP/build.gradle.kts")"; CODE="$(sed -n 's/.*versionCode = \([0-9]*\).*/\1/p' "$APP/build.gradle.kts")"
mkdir -p "$W" "$TOOLS"
# Every download is checked against a fixed SHA-256; a file that does not match is never used.
fetch() {
  local url="$1" file="$2" sum="$3"
  if [ -s "$TOOLS/$file" ] && echo "$sum  $TOOLS/$file" | sha256sum -c --quiet 2>/dev/null; then return; fi
  echo "Downloaden: $file"
  # Maven Central sometimes refuses busy addresses; Google's official mirror has the same files, and the checksum decides.
  curl -fL --retry 3 -sS -o "$TOOLS/$file.part" "$url" || { [ "${url#"$MVN"}" != "$url" ] && curl -fL --retry 3 -sS -o "$TOOLS/$file.part" "https://maven-central.storage-download.googleapis.com/maven2${url#"$MVN"}"; }
  echo "$sum  $TOOLS/$file.part" | sha256sum -c --quiet || { echo "Het controlegetal van $file klopt niet." >&2; exit 1; }
  mv "$TOOLS/$file.part" "$TOOLS/$file"
}
MVN=https://repo1.maven.org/maven2; GH=https://github.com; SHERPA=1.13.8; LLAMA=b13642; KWS=sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01
STRIP="$(command -v llvm-strip || true)"; [ -n "$STRIP" ] || STRIP="$(ls /usr/lib/llvm-*/bin/llvm-strip 2>/dev/null | tail -1 || true)"; [ -n "$STRIP" ] || { echo "llvm-strip ontbreekt (apt install llvm)." >&2; exit 1; }

# ---- native parts: llama.cpp (on-device AI) and sherpa-onnx (wake word and voice; 1.13.8 is the last line with Piper voices) -----------------------------------------
fetch "$GH/k2-fsa/sherpa-onnx/releases/download/v$SHERPA/sherpa-onnx-$SHERPA.aar" sherpa-$SHERPA.aar 633c24321e06b1fe79feafa03ea16cbc0f8a286641e2da3559bac91bdb13bd96
fetch "$GH/k2-fsa/sherpa-onnx/releases/download/kws-models/$KWS.tar.bz2" kws.tar.bz2 f170013b4716e41b62b9bfd809687c207cef798ef9bc6534d524e17af9b6561a
fetch "$GH/ggml-org/llama.cpp/releases/download/$LLAMA/llama-$LLAMA-bin-android-arm64.tar.gz" llama.tar.gz 14ad0974fe07b253c62b83ce334ad3245390bb38e98a7de1615791e68ad3f1a5
# The same program made for the graphics chip of Snapdragon phones (Adreno, through OpenCL), also by the makers of llama.cpp.
fetch "$GH/ggml-org/llama.cpp/releases/download/$LLAMA/llama-$LLAMA-bin-android-arm64-snapdragon.tar.gz" llama-gpu.tar.gz a8ce5aa9a213bf1d891486eac721333fd9bf29dacb6532d2a88bd9ca0f72a51d
fetch "$GH/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-piper-nl_NL-ronnie-medium-int8.tar.bz2" voice-nl.tar.bz2 eb16022c9c8ee48b75dc833e8a8b04e08730929ea68cde9b67e2dc712f988978
fetch "$GH/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-piper-en_GB-alan-medium-int8.tar.bz2" voice-en.tar.bz2 f0b2526c9600657141ccbbe412f6159dceedab5bab4ba4e8857d9443acb50de4
fetch "$GH/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-whisper-base.tar.bz2" ears.tar.bz2 911b2083efd7c0dca2ac3b358b75222660dc09fb716d64fbfc417ba6c99ff3de
fetch "$GH/k2-fsa/sherpa-onnx/releases/download/asr-models/silero_vad.onnx" vad.onnx 9e2449e1087496d8d4caba907f23e0bd3f78d91fa552479bb9c23ac09cbb1fd6
fetch "$MVN/wang/harlon/quickjs/wrapper-android/3.2.3/wrapper-android-3.2.3.aar" quickjs-3.2.3.aar b1d0c550818f07e411b6e6f0eb21b28d83ed2e227d6129395be9e5a2167f4f0c
fetch "$MVN/wang/harlon/quickjs/wrapper-java/3.2.3/wrapper-java-3.2.3.jar" quickjs-java-3.2.3.jar 2f795c28787ecf77b7081fdc9764ce75dc7f9d39402c56b09161625d3ce97de3
J="${APP:?}/src/main/jniLibs"; K="${APP:?}/src/main/assets/kws"; V="${APP:?}/src/main/assets/tts"; H="${APP:?}/src/main/assets/stt"
rm -rf "${W:?}/native" "${J:?}" "${K:?}" "${V:?}" "${H:?}"; mkdir -p "$H" "$W/native/ears" "$APP/libs" "$W/native/sherpa" "$W/native/llama" "$W/native/llama-gpu" "$W/native/kws" "$K"
unzip -qo "$TOOLS/sherpa-$SHERPA.aar" -d "$W/native/sherpa"; cp "$W/native/sherpa/classes.jar" "$APP/libs/sherpa-onnx.jar"
tar xzf "$TOOLS/llama.tar.gz" -C "$W/native/llama" --strip-components=1; tar xjf "$TOOLS/kws.tar.bz2" -C "$W/native/kws" --strip-components=1
for abi in $ABIS; do
  mkdir -p "$J/$abi"; cp "$W/native/sherpa/jni/$abi/libonnxruntime.so" "$W/native/sherpa/jni/$abi/libsherpa-onnx-jni.so" "$J/$abi/"
  unzip -qoj "$TOOLS/quickjs-3.2.3.aar" "jni/$abi/libquickjs-android-wrapper.so" -d "$J/$abi"
  [ "$abi" = arm64-v8a ] || continue
  for f in libggml-base libggml libllama libllama-common libmtmd libllama-server-impl; do cp "$W/native/llama/$f.so" "$J/$abi/"; done
  cp "$W"/native/llama/libggml-cpu-*.so "$J/$abi/"; cp "$W/native/llama/llama-server" "$J/$abi/libllama-server-bin.so"
  "$STRIP" --strip-unneeded "$J/$abi"/libggml*.so "$J/$abi"/libllama*.so "$J/$abi/libmtmd.so"
  # Android keeps all libraries of an app in one folder, so the ones for the graphics chip get other names, of the same length.
  G="$W/native/llama-gpu"; tar xzf "$TOOLS/llama-gpu.tar.gz" -C "$G" --strip-components=1; cp "$G/bin/llama-server" "$J/$abi/libglama-server-bin.so"
  for f in libggml-base libggml libggml-cpu libggml-rpc libggml-opencl libggml-hexagon libllama libllama-common libmtmd libllama-server-impl libadreno-opencl-kernels; do
    n="${f/libggml/libgpum}"; n="${n/libllama/libglama}"; n="${n/libmtmd/libgtmd}"; cp "$G/lib/$f.so" "$J/$abi/$n.so"; "$STRIP" --strip-unneeded "$J/$abi/$n.so"
  done
  LC_ALL=C sed -i 's/libggml/libgpum/g; s/libllama/libglama/g; s/libmtmd/libgtmd/g' "$J/$abi"/libg{pum,lama,tmd}*.so
done
P=epoch-12-avg-2-chunk-16-left-64; for n in encoder decoder joiner; do cp "$W/native/kws/$n-$P.int8.onnx" "$K/$n.onnx"; done
cp "$W/native/kws/tokens.txt" "$A/keywords.txt" "$K/"
# The built-in voice, so that JARVIS can speak on phones without a text-to-speech app. Only the Dutch and English pronunciation data goes along.
for l in nl en; do
  mkdir -p "$W/native/voice-$l" "$V/$l"; tar xjf "$TOOLS/voice-$l.tar.bz2" -C "$W/native/voice-$l" --strip-components=1
  cp "$W/native/voice-$l"/*.onnx "$V/$l/voice.onnx"; cp "$W/native/voice-$l/tokens.txt" "$V/$l/"
done
E="$W/native/voice-nl/espeak-ng-data"; mkdir -p "$V/espeak/lang/gmw"; cp "$E"/{phondata,phonindex,phontab,intonations,nl_dict,en_dict} "$V/espeak/"; cp "$E"/lang/gmw/{nl,en,en-US,en-GB-x-rp} "$V/espeak/lang/gmw/"
# Every voice names the pronunciation it needs; without that file it stays silent.
for l in nl en; do v="$(sed -n '/"espeak"/,/}/s/.*"voice": *"\([^"]*\)".*/\1/p' "$W/native/voice-$l"/*.onnx.json | head -1)"; grep -rqiE "^language +$v( |\$)" "$V/espeak/lang" || { echo "Uitspraak $v voor de stem $l ontbreekt." >&2; exit 1; }; done
# The built-in speech recognition (Whisper base, Dutch and English). The name .model lets the APK compress these files, unlike .onnx.
tar xjf "$TOOLS/ears.tar.bz2" -C "$W/native/ears" --strip-components=1 --wildcards '*/base-*.int8.onnx' '*/base-tokens.txt'
for n in encoder decoder; do mv "$W/native/ears/base-$n.int8.onnx" "$H/$n.model"; done; mv "$W/native/ears/base-tokens.txt" "$H/tokens.txt"; cp "$TOOLS/vad.onnx" "$H/"
unzip -qoj "$TOOLS/quickjs-3.2.3.aar" classes.jar -d "$W/native"; mv "$W/native/classes.jar" "$APP/libs/quickjs-android.jar"; cp "$TOOLS/quickjs-java-3.2.3.jar" "$APP/libs/quickjs.jar"
# The skills and safety checks of the computer, made ready for the phone.
(cd "$ROOT" && node scripts/phone-skills.mjs)
if [ $NATIVES = 1 ]; then echo "Onderdelen staan klaar voor Gradle."; exit 0; fi

# ---- tools --------------------------------------------------------------------------------------------------------
fetch "$MVN/org/robolectric/android-all/15-robolectric-14663667-2/android-all-15-robolectric-14663667-2.jar" android35.jar 34ffc4b2ab328bb255d5e4752a20d50f815a739dbe4340b6819057b2f56cc132
# aapt2 from Debian/Ubuntu cannot read the newer Android 15 resource table; the public ids in the Android 14 one are identical.
fetch "$MVN/org/robolectric/android-all/14-robolectric-10818077/android-all-14-robolectric-10818077.jar" android34-res.jar 6be2218c6a53fe3c57bc22ebdc723edcb7270a8a6f187545708aa5c0ed813977
fetch "$GH/JetBrains/kotlin/releases/download/v2.0.21/kotlin-compiler-2.0.21.zip" kotlinc.zip 0352c0a45bd22f80f6b26e485cd04da8047baa5de54865281fb9f89a4a7bcf2a
fetch "https://storage.googleapis.com/r8-releases/raw/8.7.18/r8lib.jar" r8.jar 58366f77067207c39a17d469de7b05701d2877212a9c55201bcb0af43e59e903
fetch "$MVN/com/squareup/okhttp3/okhttp/4.12.0/okhttp-4.12.0.jar" okhttp.jar b1050081b14bb7a3a7e55a4d3ef01b5dcfabc453b4573a4fc019767191d5f4e0
fetch "$MVN/com/squareup/okio/okio-jvm/3.6.0/okio-jvm-3.6.0.jar" okio.jar 67543f0736fc422ae927ed0e504b98bc5e269fda0d3500579337cb713da28412
fetch "$MVN/com/google/zxing/core/3.5.3/core-3.5.3.jar" zxing.jar 8d8064c1636fdaef7189dd9055c7d59950a8940a12f2293956446ec3c109fd82
fetch "$MVN/com/github/mwiede/jsch/2.28.9/jsch-2.28.9.jar" jsch-2.28.9.jar c474d2eaebc8b7d9ff019d9bec37ede5d8d9a102ceae5fcec39b79cee0402c98
fetch "$MVN/org/itadaki/bzip2/0.9.1/bzip2-0.9.1.jar" bzip2-0.9.1.jar 865a7a13dd33ef0388f675993adaf4c6f95632ba80d609d42e9d42e6343aae77
fetch "$MVN/org/bouncycastle/bcprov-jdk18on/1.87/bcprov-jdk18on-1.87.jar" bcprov-1.87.jar 12d2d3dd82a9ec15e92ec7c7943ee64f6097c6dc12c07e984f1693b77565b9aa
[ -x "$TOOLS/kotlinc/bin/kotlinc" ] || { unzip -qo "$TOOLS/kotlinc.zip" -d "$TOOLS"; chmod +x "$TOOLS/kotlinc/bin/kotlinc"; }
for t in aapt2 zipalign apksigner java javac zip; do command -v $t >/dev/null || { echo "$t ontbreekt (apt install aapt zipalign apksigner zip default-jdk-headless)." >&2; exit 1; }; done
STD="$TOOLS/kotlinc/lib/kotlin-stdlib.jar"; LIBS="$TOOLS/okhttp.jar:$TOOLS/okio.jar:$TOOLS/zxing.jar:$TOOLS/jsch-2.28.9.jar:$TOOLS/bcprov-1.87.jar:$TOOLS/bzip2-0.9.1.jar:$APP/libs/sherpa-onnx.jar:$APP/libs/quickjs.jar:$APP/libs/quickjs-android.jar"

# ---- resources ----------------------------------------------------------------------------------------------------
B="${W:?}/work"; rm -rf "${B:?}"; mkdir -p "$B/gen" "$B/classes" "$B/dex" "$B/pack/lib" "$B/test"
aapt2 compile --dir "$APP/src/main/res" -o "$B/res.zip"
sed 's/<manifest /<manifest package="nl.jarvis.app" /' "$APP/src/main/AndroidManifest.xml" > "$B/AndroidManifest.xml"
if [ $SLIM = 1 ]; then sed -i '/<service android:name="\.service\.Eyes"/d' "$B/AndroidManifest.xml"; ! grep -q BIND_ACCESSIBILITY_SERVICE "$B/AndroidManifest.xml" || { echo "Meekijken staat nog in het manifest." >&2; exit 1; }; fi
aapt2 link -o "$B/base.apk" -I "$TOOLS/android34-res.jar" --manifest "$B/AndroidManifest.xml" --java "$B/gen" -A "$APP/src/main/assets" --min-sdk-version 28 --target-sdk-version 35 --compile-sdk-version-code 35 --compile-sdk-version-name 15 --version-code "$CODE" --version-name "$VERSION" --auto-add-overlay -0 onnx "$B/res.zip"

# ---- code ---------------------------------------------------------------------------------------------------------
"$TOOLS/kotlinc/bin/kotlinc" -J-Xmx1500m -jvm-target 17 -Xjdk-release=17 -no-stdlib -no-reflect -nowarn -d "$B/classes" -cp "$TOOLS/android35.jar:$LIBS:$STD" "$APP/src/main/java" "$B/gen"
find "$B/gen" -name '*.java' -print0 | xargs -0 javac -nowarn --release 17 -d "$B/classes"
if [ $TEST = 1 ]; then
  fetch "$MVN/junit/junit/4.13.2/junit-4.13.2.jar" junit.jar 8e495b634469d64fb8acfa3495a065cbacc8a0fff55ce1e31007be4c16dc57d3; fetch "$MVN/org/hamcrest/hamcrest-core/1.3/hamcrest-core-1.3.jar" hamcrest.jar 66fdef91e9739348df7a096aa384a5685f4e875584cce89386a7a47251c4d8e9
  SSH="$TOOLS/jsch-2.28.9.jar:$TOOLS/bcprov-1.87.jar"; "$TOOLS/kotlinc/bin/kotlinc" -nowarn -d "$B/test" -cp "$TOOLS/junit.jar:$SSH" "$APP/src/main/java/nl/jarvis/app/logic" "$APP/src/main/java/nl/jarvis/app/server/Ssh.kt" "$APP/src/main/java/nl/jarvis/app/server/Machine.kt" "$APP/src/main/java/nl/jarvis/app/server/Web.kt" "$APP/src/test/java"
  java -cp "$B/test:$TOOLS/junit.jar:$TOOLS/hamcrest.jar:$SSH:$STD" org.junit.runner.JUnitCore nl.jarvis.app.LogicTest nl.jarvis.app.ServerTest nl.jarvis.app.ArenaTest nl.jarvis.app.NewTest
fi
JDK="$(java -XshowSettings:properties -version 2>&1 | sed -n "s/^ *java.home = //p")"
(cd "$B/classes" && zip -qr "$B/classes.jar" . -x 'META-INF/*')
java -Xmx2g -cp "$TOOLS/r8.jar" com.android.tools.r8.R8 --release --min-api 28 --lib "$TOOLS/android35.jar" --lib "$JDK" --pg-conf "$A/proguard-rules.pro" --output "$B/dex" "$B/classes.jar" "$STD" "$TOOLS/okhttp.jar" "$TOOLS/okio.jar" "$TOOLS/zxing.jar" "$TOOLS/jsch-2.28.9.jar" "$TOOLS/bcprov-1.87.jar" "$TOOLS/bzip2-0.9.1.jar" "$APP/libs/sherpa-onnx.jar" "$APP/libs/quickjs.jar" "$APP/libs/quickjs-android.jar"

# ---- package and sign -----------------------------------------------------------------------------------------------
cp "$B"/dex/*.dex "$B/pack/"; if [ $SLIM = 1 ]; then for a in $ABIS; do cp -r "$J/$a" "$B/pack/lib/"; done; else cp -r "$J"/* "$B/pack/lib/"; fi; unzip -qo "$TOOLS/okhttp.jar" 'okhttp3/internal/publicsuffix/publicsuffixes.gz' -d "$B/pack"
(cd "$B/pack" && zip -qr -9 "$B/base.apk" .); zipalign -f -p 4 "$B/base.apk" "$B/aligned.apk"
OUT="${OUT:-$ROOT/release/JARVIS-$VERSION.apk}"; mkdir -p "$(dirname "$OUT")"
if [ -n "${ANDROID_KEYSTORE:-}" ]; then
  : "${ANDROID_KEYSTORE_PASSWORD:?Zet ook ANDROID_KEYSTORE_PASSWORD}"
  apksigner sign --ks "$ANDROID_KEYSTORE" --ks-key-alias "${ANDROID_KEY_ALIAS:-jarvis}" --ks-pass env:ANDROID_KEYSTORE_PASSWORD --v4-signing-enabled false --min-sdk-version 28 --out "$OUT" "$B/aligned.apk"
else
  # Without a release key a test key is made on this computer. Updates only install over an app signed with the same key.
  D="${XDG_DATA_HOME:-$HOME/.local/share}/jarvis-android"; mkdir -p "$D"; chmod 700 "$D"
  [ -s "$D/test.p12" ] || keytool -genkeypair -keystore "$D/test.p12" -storetype PKCS12 -storepass jarvis-test -alias jarvis -keyalg RSA -keysize 3072 -validity 10000 -dname "CN=JARVIS test"
  echo "Let op: ondertekend met een testsleutel ($D/test.p12), niet met de releasesleutel."
  apksigner sign --ks "$D/test.p12" --ks-key-alias jarvis --ks-pass pass:jarvis-test --v4-signing-enabled false --min-sdk-version 28 --out "$OUT" "$B/aligned.apk"
fi
apksigner verify --min-sdk-version 28 "$OUT"; (cd "$(dirname "$OUT")" && sha256sum "$(basename "$OUT")" > "$(basename "$OUT").sha256"); echo "Klaar: $OUT ($(du -h "$OUT" | cut -f1))"
