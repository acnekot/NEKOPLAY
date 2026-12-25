#!/usr/bin/env bash
# Android SDK build tools + JDK 17. No AndroidX, native ABI splits or Gradle daemon.
set -euo pipefail
cd "$(dirname "$0")"
BT=${BUILD_TOOLS:-${ANDROID_HOME:-}/build-tools/35.0.0}
JAR=${ANDROID_JAR:-${ANDROID_HOME:-}/platforms/android-35/android.jar}
if [[ ! -f "$JAR" || ! -x "$BT/aapt2" ]]; then echo "Set ANDROID_HOME or BUILD_TOOLS and ANDROID_JAR" >&2; exit 1; fi
out=$PWD/build
mkdir -p "$out"
stage=$(mktemp -d "$out/tmp.XXXXXXXX")
trap 'rm -rf "$stage"' EXIT
mkdir -p "$stage"/{assets,res/drawable,classes}
cp ../ui/* "$stage/assets/"
cp ../../app/src/main/res/font/inter_800.ttf "$stage/assets/"
cp ../../app/src/main/res/mipmap-xxxhdpi/ic_launcher.png "$stage/res/drawable/icon.png"
"$BT/aapt2" compile --dir "$stage/res" -o "$stage/res.zip"
"$BT/aapt2" link -I "$JAR" --manifest AndroidManifest.xml -A "$stage/assets" -o "$stage/app.apk" "$stage/res.zip"
javac -encoding UTF-8 -source 8 -target 8 -bootclasspath "$JAR" -cp "$BT/core-lambda-stubs.jar" -d "$stage/classes" ./*.java
(cd "$stage/classes" && jar cf "$stage/classes.jar" .)
"$BT/d8" --release --min-api 21 --lib "$JAR" --output "$stage" "$stage/classes.jar"
(cd "$stage" && zip -q app.apk classes.dex)
"$BT/zipalign" -f 4 "$stage/app.apk" "$stage/aligned.apk"
if [[ -z "${LITE_KEYSTORE:-}" ]]; then
  export LITE_KEYSTORE="$out/test.jks" LITE_PASSWORD=android LITE_ALIAS=lite
  if [[ ! -f "$LITE_KEYSTORE" ]]; then
    keytool -genkeypair -keystore "$LITE_KEYSTORE" -alias lite -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=NEKOPLAY Lite local test" -storepass android -keypass android
  fi
fi
apk=$out/NEKOPLAY-Lite.apk
"$BT/apksigner" sign --ks "$LITE_KEYSTORE" --ks-key-alias "$LITE_ALIAS" --ks-pass env:LITE_PASSWORD --v1-signing-enabled true --v2-signing-enabled true --out "$apk" "$stage/aligned.apk"
"$BT/apksigner" verify --min-sdk-version 21 --verbose "$apk"
"$BT/aapt" dump badging "$apk" | grep -E '^package:|^sdkVersion:|^targetSdkVersion:'
