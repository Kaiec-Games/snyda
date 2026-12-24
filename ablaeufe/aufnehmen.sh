#!/bin/bash
# Spielt die Abläufe auf dem Emulator durch und macht die Screenshots neu.
#   ./aufnehmen.sh            alle Abläufe
#   ./aufnehmen.sh 02 07      nur diese
#   APK=../app/build/outputs/apk/probe/app-probe.apk ./aufnehmen.sh   mit dem verkleinerten Code der Release-Fassung (vorher: ./gradlew assembleProbe)
# Braucht: Emulator "Klappe_Test" (Gerätesprache Deutsch), Maestro, eine Debug-Fassung von Snyda.
cd "$(dirname "$0")" || exit 1
export JAVA_HOME=${JAVA_HOME:-/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home}
export MAESTRO_CLI_NO_ANALYTICS=1 MAESTRO_CLI_ANALYSIS_NOTIFICATION_DISABLED=true
adb=${ADB:-$HOME/Library/Android/sdk/platform-tools/adb}; maestro=${MAESTRO:-$HOME/.maestro/bin/maestro}
P=com.kaiec.videoapp; roh=../build/ablaeufe; mkdir -p "$roh" bilder; fehler=0
# Nur dieser eine Emulator, auch wenn andere Geräte angeschlossen sind.
for s in $("$adb" devices | grep -o '^emulator-[0-9]*'); do [[ $("$adb" -s $s emu avd name 2>/dev/null) == ${AVD:-Klappe_Test}* ]] && export ANDROID_SERIAL=$s; done
[ -n "$ANDROID_SERIAL" ] || { echo "Emulator ${AVD:-Klappe_Test} läuft nicht"; exit 1; }
apk=${APK:-../app/build/outputs/apk/debug/app-debug.apk}
# Mit anderem Schlüssel signiert: erst entfernen
"$adb" install -r "$apk" >/dev/null 2>&1 || { "$adb" uninstall $P >/dev/null; "$adb" install "$apk" >/dev/null || exit 1; }
# Die Stimme kommt aus der Sprachausgabe des Rechners und liegt nicht im Repo.
[ -f start/stimme.pcm ] || { say -v Anna -o "$roh/stimme.aiff" "Hallo und willkommen zu unserem Ausflug. Heute wandern wir auf einen hohen Berg. [[slnc 900]] Oben gibt es Kuchen und eine schöne Aussicht." && ffmpeg -v error -y -i "$roh/stimme.aiff" -ac 1 -ar 44100 -f s16le start/stimme.pcm; }
for x in katze.mp4 hund.mp4 stimme.pcm; do "$adb" push start/$x /data/local/tmp/videoapp-$x >/dev/null 2>&1; done
for f in flows/*.yaml; do
  n=$(basename "$f" .yaml); [ $# -gt 0 ] && [[ ! " $* " == *" ${n%%-*} "* ]] && continue
  # Aufnahmen und Exporte früherer Durchläufe stören in der Bildauswahl. Nur auf dem Test-Emulator, nie auf einem echten Handy.
  for k in images video; do for d in DCIM/Snyda Movies/Snyda; do "$adb" shell "content delete --uri content://media/external/$k/media --where \"relative_path='$d/'\"" >/dev/null; done; done
  "$adb" shell 'rm -f /sdcard/Download/Snyda-*.zip'
  start=$(sed -n 's/^# Start: //p' "$f")
  "$adb" shell pm clear $P >/dev/null
  for r in CAMERA RECORD_AUDIO; do "$adb" shell pm grant $P android.permission.$r; done
  if [[ $start == demo* ]]; then
    python3 start/film.py $start > "$roh/film.json"; "$adb" push "$roh/film.json" /data/local/tmp/videoapp-film.json >/dev/null 2>&1
    "$adb" shell "run-as $P sh -c 'd=files/films/demo; mkdir -p \$d/voice; cp /data/local/tmp/videoapp-film.json \$d/film.json; for x in katze hund; do cp /data/local/tmp/videoapp-\$x.mp4 \$d/\$x.mp4; done; cp /data/local/tmp/videoapp-stimme.pcm \$d/voice/stimme.pcm'"
  fi
  rm -rf "${roh:?}/$n"; mkdir -p "$roh/$n"
  [ -x "gesten/$n.sh" ] && { "gesten/$n.sh" "$roh/$n" "$adb" & }
  if "$maestro" --device $ANDROID_SERIAL --no-ansi test --test-output-dir "$roh/$n" "$f" > "$roh/$n/ausgabe.txt" 2>&1; then echo "ok      $n"
  else echo "FEHLER  $n"; grep -E "FAILED|not found|rror" "$roh/$n/ausgabe.txt" | head -4; fehler=1; fi
  wait
done
exit $fehler
