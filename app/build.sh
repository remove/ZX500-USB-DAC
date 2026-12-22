#!/bin/bash
# Manual APK build (no Gradle). Requires Android SDK build-tools 37,
# platform-34 and a JDK. The signing key is local and never committed.
set -euo pipefail
DIR="$(cd "$(dirname "$0")" && pwd)"
SDK="${ANDROID_SDK:-$HOME/Library/Android/sdk}"
BT="${ANDROID_BUILD_TOOLS:-$SDK/build-tools/37.0.0}"
AJ="${ANDROID_PLATFORM_JAR:-$SDK/platforms/android-34/android.jar}"
if [ -z "${JAVA_HOME:-}" ] && [ -d "/Applications/Android Studio.app/Contents/jbr/Contents/Home" ]; then
  export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
fi
export PATH="${JAVA_HOME:+$JAVA_HOME/bin:}$BT:$PATH"
KEYSTORE="${APK_KEYSTORE:-$DIR/local.keystore}"
KEY_ALIAS="${APK_KEY_ALIAS:-zx500}"
KEY_PASS="${APK_KEY_PASS:-android}"
OUTPUT="${APK_PATH:-$DIR/../ZX-DAC.apk}"
[[ "$OUTPUT" = /* ]] || OUTPUT="$PWD/$OUTPUT"

cd "$DIR"
rm -rf build
mkdir -p build/classes
[ -f "$KEYSTORE" ] || keytool -genkeypair -keystore "$KEYSTORE" \
  -storepass "$KEY_PASS" -keypass "$KEY_PASS" -alias "$KEY_ALIAS" \
  -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=ZX DAC local build"
# -J emits R.java for the string resources. The UI text lives in res/values
# (English) and res/values-zh (Chinese); Android picks by system language.
mkdir -p build/gen
PACKAGE_ARGS=(-M AndroidManifest.xml)
# Test a local signing key alongside the release without uninstalling it.
if [ "${SIDE_BY_SIDE:-0}" = 1 ]; then
  OUTPUT="$DIR/build/ZX-DAC-test.apk"
  MANIFEST=build/AndroidManifest.xml
  sed 's/android:label="ZX DAC"/android:label="ZX DAC Test"/' AndroidManifest.xml > "$MANIFEST"
  PACKAGE_ARGS=(-M "$MANIFEST" --rename-manifest-package com.zx.dac.test)
fi
aapt package -f -m "${PACKAGE_ARGS[@]}" -S res -I "$AJ" -J build/gen -F build/app-res.apk
javac -classpath "$AJ" -source 17 -target 17 -d build/classes \
  src/com/zx/dac/*.java build/gen/com/zx/dac/R.java
d8 --lib "$AJ" --min-api 28 --output build build/classes/com/zx/dac/*.class
cp build/app-res.apk build/app-unsigned.apk; (cd build && aapt add app-unsigned.apk classes.dex)
zipalign -f 4 build/app-unsigned.apk build/app-aligned.apk
apksigner sign --ks "$KEYSTORE" --ks-key-alias "$KEY_ALIAS" \
  --ks-pass "pass:$KEY_PASS" --key-pass "pass:$KEY_PASS" \
  --out "$OUTPUT" build/app-aligned.apk
apksigner verify "$OUTPUT"
echo "built $OUTPUT"
