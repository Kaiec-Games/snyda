#!/bin/bash
# Halten und Ziehen kann Maestro nicht. Das übernimmt adb, sobald das erste Bild gemacht ist.
# Aufruf durch aufnehmen.sh: $1 = Ausgabeordner, $2 = adb
for i in $(seq 120); do [ -n "$(find "$1" -name 1.png -path '*takeScreenshot*')" ] && break; sleep 0.5; done
sleep 1
"$2" shell "input motionevent DOWN 680 1300; sleep 0.9; for x in 640 600 560 520 480 450; do input motionevent MOVE \$x 1300; done"
"$2" exec-out screencap -p > "$1/2.png"
"$2" shell "input motionevent MOVE 420 1300; input motionevent UP 420 1300"
