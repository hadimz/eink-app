#!/bin/bash
# Builds EinkHA.apk with the Android SDK command-line tools only (no Gradle needed).
# Needs: JDK 11+, an Android SDK with build-tools and any platform.
# If platforms/android-17 is installed it is used, so any API newer than Android 4.2 fails to compile.
set -euo pipefail
cd "$(dirname "$0")"

SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Library/Android/sdk}}"
BT="$(ls -d "$SDK"/build-tools/* | sort -V | tail -1)"
if [ -f "$SDK/platforms/android-17/android.jar" ]; then
  PLATFORM="$SDK/platforms/android-17/android.jar"
else
  PLATFORM="$(ls -d "$SDK"/platforms/android-* | sort -V | tail -1)/android.jar"
fi
echo "build-tools: $BT"
echo "platform:    $PLATFORM"

APP=app/src/main
OUT=build
VERSION_CODE=3
VERSION_NAME=3.0

rm -rf "$OUT"
mkdir -p "$OUT/gen" "$OUT/classes" "$OUT/dex"

# Launcher icon
if [ ! -f "$APP/res/drawable-mdpi/ic_launcher.png" ]; then
  python3 tools/make_icon.py "$APP/res"
fi

echo "== resources"
"$BT/aapt2" compile --dir "$APP/res" -o "$OUT/res.zip"
"$BT/aapt2" link -o "$OUT/unsigned.apk" -I "$PLATFORM" \
  --manifest "$APP/AndroidManifest.xml" --java "$OUT/gen" \
  --min-sdk-version 17 --target-sdk-version 17 \
  --version-code "$VERSION_CODE" --version-name "$VERSION_NAME" \
  -A "$APP/assets" -0 txt \
  "$OUT/res.zip"

echo "== java"
javac -encoding UTF-8 -source 1.8 -target 1.8 -Xlint:-options \
  -bootclasspath "$PLATFORM" -d "$OUT/classes" \
  $(find "$APP/java" "$OUT/gen" -name '*.java')

echo "== dex"
"$BT/d8" --release --min-api 17 --lib "$PLATFORM" --output "$OUT/dex" \
  $(find "$OUT/classes" -name '*.class')

echo "== package"
cp "$OUT/unsigned.apk" "$OUT/with-dex.apk"
(cd "$OUT/dex" && zip -q -j ../with-dex.apk classes.dex)
"$BT/zipalign" -f -p 4 "$OUT/with-dex.apk" "$OUT/aligned.apk"

# A local signing key, created once. Keep it: updates must be signed with the same key.
KS=keystore/einkha.jks
if [ ! -f "$KS" ]; then
  mkdir -p keystore
  keytool -genkeypair -keystore "$KS" -storepass android -keypass android \
    -alias einkha -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=E-Ink HA Dashboard" >/dev/null 2>&1
fi

echo "== sign"
# --min-sdk-version 17 makes apksigner use a v1 (JAR) signature with SHA-1, which Android 4.2 requires.
"$BT/apksigner" sign --ks "$KS" --ks-pass pass:android --key-pass pass:android \
  --min-sdk-version 17 --out EinkHA.apk "$OUT/aligned.apk"
"$BT/apksigner" verify --min-sdk-version 17 EinkHA.apk

echo
echo "Built $(pwd)/EinkHA.apk"
