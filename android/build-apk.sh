#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
export JAVA_HOME="$ROOT/toolchain/amazon-corretto-17.0.21.1.2-linux-x64"
export ANDROID_HOME="$ROOT/toolchain/android-sdk"
export PATH="$JAVA_HOME/bin:$PATH"
BT="$ANDROID_HOME/build-tools/35.0.0"
PLATFORM="$ANDROID_HOME/platforms/android-35/android.jar"
APP="$ROOT/android/app/src/main"
OUT="$ROOT/android/build"
rm -rf "$OUT"; mkdir -p "$OUT/res" "$OUT/classes" "$OUT/dex"
"$BT/aapt2" compile --dir "$APP/res" -o "$OUT/res/res.zip"
"$BT/aapt2" link -o "$OUT/unsigned.apk" -I "$PLATFORM" --manifest "$APP/AndroidManifest.xml" -A "$APP/assets" --java "$OUT" "$OUT/res/res.zip" --min-sdk-version 26 --target-sdk-version 35 --version-code 195 --version-name 1.9.5
"$JAVA_HOME/bin/javac" -encoding UTF-8 -source 17 -target 17 -classpath "$PLATFORM:$ROOT/android/libs/jsch-0.2.21.jar" -d "$OUT/classes" "$OUT/com/todaplayer/app/R.java" "$APP/java/com/todaplayer/app/MainActivity.java" "$APP/java/com/todaplayer/app/PlaybackService.java" "$APP/java/com/todaplayer/app/UpdateApkProvider.java" "$APP/java/com/todaplayer/app/ToDaWidgetProvider.java" "$APP/java/com/todaplayer/app/DlnaCast.java" "$APP/java/com/todaplayer/app/Chromecast.java" "$APP/java/is/xyz/mpv/MPVLib.java"
"$BT/d8" --lib "$PLATFORM" --min-api 26 --output "$OUT/dex" $(find "$OUT/classes" -name '*.class') "$ROOT/android/libs/jsch-0.2.21.jar"
cd "$OUT/dex" && zip -q ../unsigned.apk classes*.dex
mkdir -p "$OUT/lib/arm64-v8a" && cp "$APP/jniLibs/arm64-v8a/"*.so "$OUT/lib/arm64-v8a/" && cd "$OUT" && zip -q unsigned.apk lib/arm64-v8a/*.so
"$BT/zipalign" -f 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"
if [ ! -f "$ROOT/android/debug.keystore" ]; then
  "$JAVA_HOME/bin/keytool" -genkeypair -keystore "$ROOT/android/debug.keystore" -storepass android -keypass android -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=ToDa Player,O=ToDa,C=KR"
fi
"$BT/apksigner" sign --ks "$ROOT/android/debug.keystore" --ks-pass pass:android --key-pass pass:android --out "$ROOT/android/ToDaPlayer-Android-FullCodec-v1.9.5.apk" "$OUT/aligned.apk"
"$BT/apksigner" verify --verbose "$ROOT/android/ToDaPlayer-Android-FullCodec-v1.9.5.apk"
"$BT/aapt2" dump badging "$ROOT/android/ToDaPlayer-Android-FullCodec-v1.9.5.apk" | head -20
ls -lh "$ROOT/android/ToDaPlayer-Android-FullCodec-v1.9.5.apk"
sha256sum "$ROOT/android/ToDaPlayer-Android-FullCodec-v1.9.5.apk"
