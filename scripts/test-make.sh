#!/usr/bin/env bash
# Tests making apps and plugins on the phone against an imitation of GitHub. Nothing is sent to the real GitHub.
# Needs the tools that scripts/build-apk.sh downloads. Usage: scripts/test-make.sh [--keep dir]
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"; APP="${ROOT:?}/android/app"; T="${JARVIS_APK_TOOLS:-$ROOT/android/build/tools}"; B="$ROOT/android/build/test-make"; [ "${1:-}" = --keep ] && B="$(realpath -m "$2")"
[ -x "$T/kotlinc/bin/kotlinc" ] && [ -s "$T/junit.jar" ] || { echo "Voer eerst scripts/build-apk.sh --test uit." >&2; exit 1; }
rm -rf "${B:?}/classes" "${B:?}/samples"; mkdir -p "$B/classes"; J="$B/json.jar"
# Android's own JSON code, so the tests see the same behaviour as the phone.
[ -s "$J" ] || { mkdir -p "$B/json"; unzip -qo "$T/android35.jar" 'org/json/*' -d "$B/json"; (cd "$B/json" && zip -qr "$J" .); }
CP="$J:$T/okhttp.jar:$T/okio.jar:$T/junit.jar:$T/hamcrest.jar:$T/kotlinc/lib/kotlin-stdlib.jar"; S="$APP/src/main/java/nl/jarvis/app"
"$T/kotlinc/bin/kotlinc" -J-Xmx1200m -jvm-target 17 -no-stdlib -no-reflect -nowarn -d "$B/classes" -cp "$CP" "$S/net/Http.kt" "$S/git/GitHub.kt" "$S/make/Kinds.kt" "$S/make/Project.kt" "$S/make/Check.kt" "$S/make/Maker.kt" "$S/make/ApkSign.kt" "$APP/src/test/make"
java -cp "$B/classes:$CP" org.junit.runner.JUnitCore nl.jarvis.app.MakeTest
