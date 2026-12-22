#!/bin/bash
set -euo pipefail
src="$(cd "$(dirname "$0")" && pwd)"
out=${1:?build directory}
sdk="${ANDROID_SDK:-$HOME/Library/Android/sdk}"
jar="${ANDROID_PLATFORM_JAR:-$sdk/platforms/android-34/android.jar}"
export PATH="${JAVA_HOME:-/Applications/Android Studio.app/Contents/jbr/Contents/Home}/bin:${ANDROID_BUILD_TOOLS:-$sdk/build-tools/37.0.0}:$PATH"
mkdir -p "$out/classes"
javac -source 17 -target 17 -classpath "$jar" -d "$out/classes" "$src"/stubs/android/os/*.java "$src/Receiver.java" "$src/StreamStats.java"
d8 --min-api 28 --lib "$jar" --classpath "$out/classes" --output "$out/receiver.jar" "$out"/classes/zx/*.class
