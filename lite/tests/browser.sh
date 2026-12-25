#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
CHROME=${CHROME:-/Applications/Google Chrome.app/Contents/MacOS/Google Chrome}
mkdir -p build/web
cp ../ui/* bridge.js interact.js ../../app/src/main/res/font/inter_800.ttf build/web/
cd build/web
sed -e 's|<script src="core.js">|<script src="bridge.js"></script><script src="core.js">|' -e 's|</body>|<script src="interact.js"></script></body>|' ../../../ui/index.html >index.html
flags=(--headless --no-first-run --no-default-browser-check --disable-gpu --disable-background-networking --user-data-dir="$PWD/profile")
"$CHROME" "${flags[@]}" --dump-dom "file://$PWD/index.html" > result.html 2>chrome.log
grep -oE 'PASS [0-9]+' result.html || { tail -c 350 result.html; exit 1; }
cat > frames.html <<HTML
<body style="margin:0;background:#15171c;display:flex;gap:12px"><iframe src="index.html#home" width="390" height="824" frameborder="0"></iframe><iframe src="index.html#player" width="390" height="824" frameborder="0"></iframe><iframe src="index.html#library" width="390" height="824" frameborder="0"></iframe></body>
HTML
"$CHROME" "${flags[@]}" --window-size=1194,824 --screenshot="$PWD/screens.png" "file://$PWD/frames.html" 2>>chrome.log
