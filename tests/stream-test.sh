#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -f "$out"/com/zx/dac/*.class "$out"/zx/*.class; rmdir "$out/com/zx/dac" "$out/com/zx" "$out/com" "$out/zx" "$out"' EXIT
javac -d "$out" app/src/com/zx/dac/ChargeSteps.java tests/ChargeStepsTest.java \
    app/src/com/zx/dac/StreamReadings.java receiver/StreamStats.java \
    tests/StreamReadingsTest.java tests/StreamStatsTest.java
java -ea -cp "$out" com.zx.dac.ChargeStepsTest
java -ea -cp "$out" com.zx.dac.StreamReadingsTest
java -ea -cp "$out" zx.StreamStatsTest
