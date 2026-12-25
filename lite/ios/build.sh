#!/usr/bin/env bash
# Point IOS_SDK to a device SDK with both ARMv7 and ARM64 stubs. No signing keys required.
set -euo pipefail
cd "$(dirname "$0")"
sdk=${IOS_SDK:-$(xcrun --sdk iphoneos --show-sdk-path)}
out=$PWD/build
mkdir -p "$out"
stage=$(mktemp -d "$out/tmp.XXXXXXXX")
trap 'rm -rf "$stage"' EXIT
app="$stage/Payload/NekoLite.app"
mkdir -p "$app/ui"
cp Info.plist "$app/"
plutil -lint "$app/Info.plist"
cp ../ui/* "$app/ui/"
cp ../../app/src/main/res/font/inter_800.ttf "$app/ui/"
for pair in 120:60@2x 180:60@3x 152:76@2x 167:83.5@2x; do
  n=${pair%%:*}
  sips -z "$n" "$n" ../../design/icon/full.png --out "$app/Icon${pair#*:}.png" >/dev/null
done
# Launch images allow older 4" and 4.7" displays to use the full screen.
for pair in 1136:640:568h@2x 1334:750:667h@2x 2208:1242:736h@3x; do
  h=${pair%%:*}; rest=${pair#*:}; w=${rest%%:*}
  sips -z 152 152 ../../design/icon/full.png --out "$stage/logo.png" >/dev/null
  sips -p "$h" "$w" --padColor 1B1D21 "$stage/logo.png" --out "$app/Default-${pair##*:}.png" >/dev/null
done
bins=()
for arch in armv7 arm64; do
  bin="$stage/$arch"
  clang -arch "$arch" -fobjc-arc -Os -Werror=unguarded-availability -miphoneos-version-min=10.0 -isysroot "$sdk" \
    -Wl,-ld_classic -framework UIKit -framework Foundation -framework WebKit -framework AVFoundation \
    -framework CoreMedia -framework MediaPlayer -framework CoreGraphics -framework ImageIO Main.m -o "$bin"
  bins+=("$bin")
done
lipo -create "${bins[@]}" -output "$app/NekoLite"
lipo -info "$app/NekoLite"
otool -arch all -l "$app/NekoLite" | grep -A3 LC_VERSION_MIN_IPHONEOS
codesign --force --sign - --timestamp=none "$app"
(cd "$stage" && zip -qry "$stage/Lite.ipa" Payload)
mv "$stage/Lite.ipa" "$out/NEKOPLAY-Lite-unsigned.ipa"
