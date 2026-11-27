#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Builds the UN1CA Settings dashboard (status card, quick toggles, restart
# banner, daily OTA/keybox check) and regenerates its SecSettings smali patch.
set -euo pipefail
HERE=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
SDK="${ANDROID_HOME:-$HOME/Android/Sdk}"
ANDROID_JAR="${ANDROID_JAR:-$SDK/platforms/android-37.0/android.jar}"
D8="${D8:-$SDK/build-tools/37.0.0/d8}"
WORK=$(mktemp -d /tmp/unica-dashboard-build.XXXXXX)
mkdir -p "$WORK/stubs" "$WORK/keybox" "$WORK/classes" "$WORK/tests" "$WORK/dex"
mapfile -t STUBS < <(find "$HERE/stubs" -name '*.java' -type f | sort)
mapfile -t KEYBOX < <(find "$HERE/../keybox/java" -name '*.java' -type f | sort)
mapfile -t SOURCES < <(find "$HERE/java" -name '*.java' -type f | sort)
JAVAC=(javac -encoding UTF-8 -source 8 -target 8 -Xlint:-options)
# Stubs and the keybox parsers are compile-time references only; SecSettings
# already ships the real classes (keybox via patch 0011).
"${JAVAC[@]}" -cp "$ANDROID_JAR" -d "$WORK/stubs" "${STUBS[@]}"
"${JAVAC[@]}" -cp "$ANDROID_JAR" -d "$WORK/keybox" "${KEYBOX[@]}"
"${JAVAC[@]}" -cp "$WORK/stubs:$WORK/keybox:$ANDROID_JAR" -d "$WORK/classes" "${SOURCES[@]}"
"${JAVAC[@]}" -cp "$WORK/classes:$WORK/stubs:$WORK/keybox:$ANDROID_JAR" -d "$WORK/tests" "$HERE/tests/DashboardTest.java"
java -cp "$WORK/tests:$WORK/classes:$WORK/stubs:$WORK/keybox:$ANDROID_JAR" io.mesalabs.unica.dashboard.DashboardTest
jar cf "$WORK/classes.jar" -C "$WORK/classes" .
jar cf "$WORK/stubs.jar" -C "$WORK/stubs" .
jar cf "$WORK/keybox.jar" -C "$WORK/keybox" .
"$D8" --min-api 35 --lib "$ANDROID_JAR" --classpath "$WORK/stubs.jar" --classpath "$WORK/keybox.jar" \
    --output "$WORK/dex" "$WORK/classes.jar"
baksmali disassemble --api 35 "$WORK/dex/classes.dex" -o "$WORK/smali"
smali assemble --api 35 "$WORK/smali" -o "$WORK/verified.dex"
python3 "$HERE/generate-patch.py" "$WORK/smali"
echo "Compiler output retained at $WORK"
