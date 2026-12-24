#!/bin/zsh
# Renders icon and feature graphics from store/src with headless Chrome.
cd ${0:A:h}
shot() { "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome" --headless=new --disable-gpu --hide-scrollbars --force-device-scale-factor=1 --allow-file-access-from-files --window-size=$3 --screenshot=$PWD/$2 file://$PWD/src/$1.html 2>/dev/null; magick $2 -alpha off $2; echo $2; }
shot icon icon-512.png 512,512
shot feature feature-1024x500.png 1024,500
shot feature_de feature_de-1024x500.png 1024,500
