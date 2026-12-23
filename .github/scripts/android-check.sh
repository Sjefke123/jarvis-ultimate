#!/usr/bin/env bash
# Installs the APK on a running emulator, opens it and checks that it keeps running without a crash.
set -euo pipefail
apk=$(find android/app/build/outputs/apk/debug -name '*.apk' | head -1); mkdir -p test-results
adb install -r "$apk"
pkg=$(adb shell pm list packages | tr -d '\r' | sed -n 's/^package:\(.*jarvis.*\)$/\1/p' | head -1); [ -n "$pkg" ] || { echo 'App niet geïnstalleerd'; exit 1; }
act=$(adb shell cmd package resolve-activity --brief "$pkg" | tr -d '\r' | tail -1); adb logcat -c
adb shell am start -W -n "$act"; sleep 12
adb exec-out screencap -p > test-results/android-start.png; adb logcat -d > test-results/logcat.txt
adb shell pidof "$pkg" || { grep -A25 'FATAL EXCEPTION' test-results/logcat.txt || true; echo 'App is gestopt'; exit 1; }
if grep -A3 'FATAL EXCEPTION' test-results/logcat.txt | grep -q "$pkg"; then exit 1; fi
adb install -r "$apk"; adb shell am start -W -n "$act"; sleep 4; adb shell pidof "$pkg"
echo "Geïnstalleerd, gestart en bijgewerkt: $pkg"
