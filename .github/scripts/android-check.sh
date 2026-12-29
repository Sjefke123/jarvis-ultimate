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

# Walk through the screens like a user and keep a picture of each. A crash anywhere fails the check.
ui() { adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1 && adb exec-out cat /sdcard/ui.xml; }
# Taps the middle of the first element whose text or description is one of the arguments.
tap() {
  local xy; xy=$(ui | python3 -c '
import re,sys
x=sys.stdin.read()
for want in sys.argv[1:]:
    for node in re.findall(r"<node [^>]*>",x):
        a=dict(re.findall(r"([\w-]+)=\"([^\"]*)\"",node))
        if want in (a.get("text"),a.get("content-desc")):
            x1,y1,x2,y2=map(int,re.findall(r"\d+",a["bounds"])); print((x1+x2)//2,(y1+y2)//2); sys.exit()
' "$@")
  [ -n "$xy" ] || { echo "Niet gevonden op het scherm: $*"; missing=1; return 1; }
  adb shell input tap $xy; sleep 3
}
shot() { adb exec-out screencap -p > "test-results/$1.png"; ui | grep -o 'text="[^"]\+"' | cut -d'"' -f2 > "test-results/$1.txt" || true
  adb shell pidof "$pkg" >/dev/null || { adb logcat -d | grep -A30 'FATAL EXCEPTION' || true; echo "App is gestopt bij $1"; exit 1; }; echo "== $1: $(tr '\n' '|' < "test-results/$1.txt" | cut -c1-400)"; }
missing=0
# Coordinates follow the size of the screen.
read -r W H <<<"$(adb shell wm size | grep -o '[0-9]*x[0-9]*' | tail -1 | tr x ' ')"
up() { adb shell input swipe $((W/2)) $((H*3/4)) $((W/2)) $((H/4)) 300; sleep 2; }
adb shell input keyevent 4; sleep 1; adb shell am start -W -n "$act"; sleep 6; shot 01-welkom
tap "Look around first" "Eerst rondkijken" || true; shot 02-toestemmingen
tap "Continue" "Verder" || { up; tap "Continue" "Verder" || true; }; shot 03-gesprek
tap "Skills" || true; shot 04-skills
tap "Skill store" "Skillwinkel" || true; shot 05-winkel; adb shell input keyevent 4; sleep 2
tap "Servers" || true; shot 06-servers
tap "Control" "Bediening" || true; shot 07-bediening; adb shell input keyevent 4; sleep 2
tap "More" "Meer" || true; shot 08-meer
tap "Memory" "Geheugen" || true; shot 09-geheugen; adb shell input keyevent 4; sleep 2
tap "Connections and plugins" "Verbindingen en plugins" || true; shot 10-verbindingen
tap "Browse connectors" "Verbindingen zoeken" || { up; tap "Browse connectors" "Verbindingen zoeken" || true; }; shot 11-verbindingen-zoeken; if ui | grep -q "Hugging Face"; then adb shell input keyevent 4; sleep 2; fi
tap "More" "Meer" || true; tap "Choose AI" "AI kiezen" || true; shot 12-ai; adb shell input keyevent 4; sleep 2
tap "More" "Meer" || true; tap "Settings" "Instellingen" || true; shot 13-instellingen; adb shell input keyevent 4; sleep 2
# A question that needs no AI, typed like a user would.
tap "Chat" "Gesprek" || true; tap "Ask something or give a command" "Vraag iets of geef een opdracht" || true
adb shell input text "wat%skun%sje"; adb shell input keyevent 66; sleep 2; tap "Send" "Versturen" || true; sleep 4; shot 14-antwoord
# Two things that need the real internet. The app is started anew for each, so an earlier step can't disturb it.
for x in RECORD_AUDIO POST_NOTIFICATIONS CAMERA ACTIVITY_RECOGNITION READ_CONTACTS READ_CALENDAR ACCESS_COARSE_LOCATION; do adb shell pm grant "$pkg" "android.permission.$x" 2>/dev/null || true; done
seen() { ui | grep -qE "$1"; }
fresh() { adb shell am force-stop "$pkg"; adb shell am start -W -n "$act" >/dev/null; sleep 6
  if seen "Hallo, ik ben JARVIS|Hello, I am JARVIS"; then up; tap "Look around first" "Eerst rondkijken" || true; fi
  if seen "Alles bedienen|Control everything"; then tap "Control everything" "Alles bedienen" || true; sleep 3; fi
  # Questions JARVIS asks once, such as listening in the background.
  for i in 1 2 3; do if seen "Niet nu|Not now"; then tap "Not now" "Niet nu" || true; else break; fi; done; }
fresh; tap "Ask something or give a command" "Vraag iets of geef een opdracht" || true
adb shell input text "wie%sis%sEinstein"; sleep 2; adb shell input keyevent 66; sleep 3; tap "Send" "Versturen" || true; sleep 10; shot 15-wikipedia
fresh; tap "More" "Meer" || true; tap "Connections and plugins" "Verbindingen en plugins" || true; up
tap "Browse connectors" "Verbindingen zoeken" || { up; tap "Browse connectors" "Verbindingen zoeken" || true; }
tap "Search" "Zoeken" || true; adb shell input text "github"; sleep 2; adb shell input keyevent 111; sleep 2
for i in 1 2 3 4 5 6 7 8 9 10; do ui | grep -qiE "public connectors|openbare verbindingen" && break; up; done
tap "Search thousands of public connectors for “github”" "Zoek “github” in duizenden openbare verbindingen" || true; sleep 12; up; shot 16-openbare-lijst
adb logcat -d > test-results/logcat.txt
if grep -A3 'FATAL EXCEPTION' test-results/logcat.txt | grep -q "$pkg"; then grep -A30 'FATAL EXCEPTION' test-results/logcat.txt; exit 1; fi
[ "$missing" = 0 ] && echo "Alle schermen geopend." || echo "Let op: niet alles werd op het scherm gevonden; zie hierboven."
