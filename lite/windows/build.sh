#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
mkdir -p build
if [[ ! -f build/miniaudio.h ]]; then
  curl -fsSL https://raw.githubusercontent.com/mackron/miniaudio/0.11.21/miniaudio.h -o build/miniaudio.h
fi
echo '6b2029714f8634c4d7c70cc042f45074e0565766113fc064f20cd27c986be9c9  build/miniaudio.h' | shasum -a 256 -c -
cc=("${ZIG:-zig}" cc -target x86-windows.xp-gnu -mcpu=pentium4 -Os -g0 -DWINVER=0x0501 -D_WIN32_WINNT=0x0501 -Ibuild)
"${cc[@]}" -c audio.c -o build/audio.o
"${cc[@]}" -Wall -c main.c -o build/main.o
"${cc[@]}" build/main.o build/audio.o -lgdi32 -lgdiplus -luser32 -lcomdlg32 -lole32 -lshell32 -lwininet -v -o build/probe.exe >build/link.log 2>&1 || { cat build/link.log; exit 1; }
python3 link.py
