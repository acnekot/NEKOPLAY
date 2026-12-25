#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
node --check ../ui/app.js
node core.js
mkdir -p build
cc -std=c99 -Wall -Wextra -Werror lyrics.c -o build/lyrics
build/lyrics
cc -std=c99 -Wall -Wextra -Werror meta.c -o build/meta
build/meta
cc -std=c99 -Wall -Wextra -Werror webdav.c -o build/webdav
build/webdav
echo 'Native lyrics, metadata, and WebDAV passed.'
