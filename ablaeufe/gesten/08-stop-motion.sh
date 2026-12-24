#!/bin/bash
# Fünfmal auslösen. Maestro wartet auf ein ruhiges Bild, das gibt es bei offener Kamera nie.
for i in $(seq 160); do [ -n "$(find "$1" -name 2.png -path '*takeScreenshot*')" ] && break; sleep 0.5; done
sleep 0.5
for i in 1 2 3 4 5; do "$2" shell input tap 540 2163; sleep 1.2; done
