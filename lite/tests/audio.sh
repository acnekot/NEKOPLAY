#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
mkdir -p build
cc -O1 -I../windows/build audio.c -o build/audio -lm
cd build
python3 - <<'PY'
import wave
with wave.open("静音.wav","wb") as f:
    f.setparams((2,2,44100,0,'NONE','not compressed'))
    f.writeframes(bytes(44100*4))
# 40 silent MPEG-1 Layer III frames at 128 kb/s, 44.1 kHz. Empty granules.
with open("silent.mp3","wb") as f:
    f.write((bytes.fromhex("fffb9000")+bytes(413))*40)
PY
files=("静音.wav" silent.mp3)
if command -v ffmpeg >/dev/null; then
    ffmpeg -v error -y -i "静音.wav" sample.flac
    ffmpeg -v error -y -i "静音.wav" sample.mp3
    files+=(sample.flac sample.mp3)
elif command -v afconvert >/dev/null; then
    afconvert -f flac -d flac "静音.wav" sample.flac
    files+=(sample.flac)
fi
./audio "${files[@]}"
