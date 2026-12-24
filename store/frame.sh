#!/bin/zsh
# Frames raw phone screenshots for Google Play (1080x1920, 9:16) with a caption.
# Usage: ./frame.sh raw.png "Caption" out.png
set -e
here=${0:A:h}
raw=${1:A}; caption=$2; out=${3:A}
F=$here/../app/src/main/res/font
tmp=$(mktemp -d)
cat > $tmp/f.html <<HTML
<!doctype html><html><head><meta charset="utf-8"><style>
@font-face{font-family:Fredoka;src:url("file://$F/fredoka.ttf")}
html,body{margin:0;width:1080px;height:1920px;overflow:hidden}
body{background:radial-gradient(circle at 15% 0%,#5a1f5e 0,transparent 45%),radial-gradient(circle at 100% 100%,#123f57 0,transparent 50%),#0E0A1F;
 font-family:Fredoka;display:flex;flex-direction:column;align-items:center}
h1{color:#fff;font-size:74px;font-weight:600;line-height:1.12;text-align:center;margin:62px 40px 0;height:166px;display:flex;align-items:center}
.phone{margin-top:44px;width:690px;border-radius:56px;padding:16px;background:#251C47;box-shadow:0 30px 80px rgba(0,0,0,.55)}
.phone img{display:block;width:100%;border-radius:42px}
</style></head><body><h1><span>$caption</span></h1><div class="phone"><img src="file://$raw"></div></body></html>
HTML
"/Applications/Google Chrome.app/Contents/MacOS/Google Chrome" --headless=new --disable-gpu --hide-scrollbars \
  --force-device-scale-factor=1 --allow-file-access-from-files --window-size=1080,1920 \
  --screenshot=$out file://$tmp/f.html 2>/dev/null
magick $out -alpha off $out
rm -rf $tmp; echo "$3"
