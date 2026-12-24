#!/bin/bash
# Hält den rechten Griff fest, damit das Bild während des Ziehens entsteht.
for i in $(seq 160); do [ -n "$(find "$1" -name 2.png -path '*takeScreenshot*')" ] && break; sleep 0.5; done
sleep 1
"$2" shell "input motionevent DOWN 639 1861; for x in 670 700 740 780 820; do input motionevent MOVE \$x 1861; done"; sleep 0.8
"$2" exec-out screencap -p > "$1/3.png"
"$2" shell "input motionevent UP 820 1861"
