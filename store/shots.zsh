# The pictures, in the order of the store page. Read by screens.sh, once per language.
if want 1-cards; then
  open; tap "Karte 2" "Card 2" 2; snap 1-cards
  frame 1-cards "Filme aus Karten" "Films made of cards"
fi
if want 2-stop-motion; then
  home; tap "Bauklötze" "Building blocks" 3; tap "Karte 1" "Card 1" 2; drag 540 2200 540 1700; tap "Weiterdrehen" "Keep shooting" 5; snap 2-stop-motion
  # The emulator's camera sees a living room. In its place goes what the app would show over a table with blocks: the next picture, the last one at 45 %.
  magick demo/media/toys08.jpg \( demo/media/toys07.jpg -alpha set -channel A -evaluate set 45% +channel \) -composite -resize 870x1546\! \
    \( -size 870x1546 xc:black -fill white -draw "roundrectangle 0,0 869,1545 52,52" \) -alpha off -compose CopyOpacity -composite $tmp/view.png
  magick $raw/2-stop-motion.png $tmp/view.png -geometry +105+228 -compose over -composite $raw/2-stop-motion.png
  frame 2-stop-motion "Stop-Motion,<br>Bild für Bild" "Stop motion,<br>frame by frame"
fi
if want 3-music; then
  open; drag 900 1200 250 1200; tap "Karte 5" "Card 5" 2; tap "Karte 5" "Card 5" 2; snap 3-music
  frame 3-music "Zeichne ein, wie<br>die Musik klingt" "Draw how the<br>music should feel"
fi
if want 5-captions; then
  open; sh input tap 277 968; sleep 2; tap "Untertitel" "Captions" 3; snap 5-captions
  frame 5-captions "Stimme und Untertitel" "Voice and captions"
fi
# after the captions, because the effect stays in the film
if want 4-effects; then
  open; tap "Karte 2" "Card 2" 2; tap "Effekte" "Effects" 3; tap "Comic" "Comic" 3; snap 4-effects
  frame 4-effects "Effekte mit Geräusch" "Effects with sound"
fi
if want 6-templates; then
  home; snap 6-templates
  frame 6-templates "Vorlagen füllen<br>oder selbst machen" "Fill templates<br>or make your own"
fi
