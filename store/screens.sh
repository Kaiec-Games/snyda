#!/bin/zsh
# Takes the store screenshots from the demo films: screens.sh [de|en] [names…]
# Needs the emulator Klappe_Test, ./gradlew assembleProbe, ffmpeg and ImageMagick. Raw pictures: build/store/<lang>.
cd ${0:A:h}; P=com.kaiec.videoapp; adb=~/Library/Android/sdk/platform-tools/adb
for s in $($adb devices | grep -o '^emulator-[0-9]*'); do [[ $($adb -s $s emu avd name 2>/dev/null) == ${AVD:-Klappe_Test}* ]] && export ANDROID_SERIAL=$s; done
[ -n "$ANDROID_SERIAL" ] || { echo "Emulator ${AVD:-Klappe_Test} is not running"; exit 1; }
langs=(de en); [[ $1 == (de|en) ]] && { langs=($1); shift; }; only=($@)
tmp=$(mktemp -d); trap 'rm -rf $tmp' EXIT
sh() { $adb shell "$@"; }
# where a text or label is: "x y", nothing if it isn't there
at() { $adb exec-out uiautomator dump /dev/tty 2>/dev/null > $tmp/ui.xml; python3 -I - "$1" $tmp/ui.xml <<'Y'
import html, re, sys
for n in re.findall(r'<node[^>]*>', open(sys.argv[2]).read()):
    if any(re.fullmatch(sys.argv[1], html.unescape(v), re.S) for v in re.findall(r' (?:text|content-desc)="([^"]*)"', n)):
        a, b, c, d = map(int, re.findall(r'\d+', re.search(r'bounds="([^"]*)"', n)[1])); print((a + c) // 2, (b + d) // 2); break
Y
}
# tap <de> <en>: waits for the element, then taps it
tap() { local w=$1 p; [[ $l == en ]] && w=$2; for i in {1..15}; do p=$(at "$w"); [ -n "$p" ] && { sh input tap $p; sleep ${3:-1}; return; }; sleep .5; done; echo "not found: $w"; return 1; }
drag() { sh input swipe $@ 600; sleep 1; }
want() { (( ! $#only || $only[(Ie)$1] )); }
snap() { $adb exec-out screencap -p > $raw/$1.png; }
frame() { ./frame.sh $raw/$1.png "$([[ $l == de ]] && echo $2 || echo $3)" screens/$l/$1.png; }
# starts fresh on the start page
home() { sh am force-stop $P; sh am start -W -n $P/.MainActivity >/dev/null; sleep 2; }
open() { home; tap "Endlich Ferien.*" "Holiday at last.*" 4; }
$adb install -r ../app/build/outputs/apk/probe/app-probe.apk >/dev/null || exit 1
for r in CAMERA RECORD_AUDIO; do sh pm grant $P android.permission.$r; done
sh settings put global sysui_demo_allowed 1; demo() { sh am broadcast -a com.android.systemui.demo -e command $@ >/dev/null; }
demo enter; demo clock -e hhmm 1000; demo battery -e level 100 -e plugged false; demo network -e fully true -e wifi show -e level 4 -e mobile hide; demo notifications -e visible false
for l in $langs; do
  raw=$PWD/../build/store/$l; mkdir -p $raw screens/$l
  sh am force-stop $P; sh run-as $P rm -rf files/films; sh cmd locale set-app-locales $P --locales $l
  rm -rf $tmp/films; python3 demo/film.py $l $tmp/films
  for f in demo turm krone; do
    cp demo/media/*.{jpg,mp4} $tmp/films/$f/; mkdir -p $tmp/films/$f/{voice,frames}; mv $tmp/films/$f/toys*.jpg $tmp/films/$f/frames/
  done
  COPYFILE_DISABLE=1 tar -C $tmp -cf $tmp/films.tar films; $adb push $tmp/films.tar /data/local/tmp/snyda-films.tar >/dev/null; sh "run-as $P sh -c 'mkdir -p files; tar -C files -xf /data/local/tmp/snyda-films.tar'"; sh rm /data/local/tmp/snyda-films.tar
  source ./shots.zsh
done
demo exit
