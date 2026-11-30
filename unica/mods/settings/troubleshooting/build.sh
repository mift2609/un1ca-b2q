#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
set -euo pipefail
SOURCE_DIR=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
python3 "$SOURCE_DIR/compile-catalog.py"
SDK="${ANDROID_HOME:-$HOME/Android/Sdk}"
ANDROID_JAR="${ANDROID_JAR:-$SDK/platforms/android-37.0/android.jar}"
D8="${D8:-$SDK/build-tools/37.0.0/d8}"
WORK=$(mktemp -d /tmp/unica-troubleshooting-build.XXXXXX)
mkdir -p "$WORK/classes" "$WORK/dex"
mapfile -t SOURCES < <(find "$SOURCE_DIR/java" -type f -name '*.java' | sort)
# M3E kit: compile-only (shipped by patch 0020); generate-patch.py packages only the troubleshooting classes.
mkdir -p "$WORK/m3e"
mapfile -t KIT < <(find "$SOURCE_DIR/../m3e/java" -type f -name '*.java' | sort)
javac -encoding UTF-8 -source 8 -target 8 -Xlint:-options -classpath "$ANDROID_JAR" -d "$WORK/m3e" "${KIT[@]}"
jar cf "$WORK/m3e.jar" -C "$WORK/m3e" .
javac -encoding UTF-8 -source 8 -target 8 -Xlint:-options -classpath "$ANDROID_JAR:$WORK/m3e.jar" -d "$WORK/classes" "${SOURCES[@]}"
jar cf "$WORK/classes.jar" -C "$WORK/classes" .
"$D8" --min-api 35 --lib "$ANDROID_JAR" --classpath "$WORK/m3e.jar" --output "$WORK/dex" "$WORK/classes.jar"
baksmali disassemble --api 35 "$WORK/dex/classes.dex" -o "$WORK/smali"
smali assemble --api 35 "$WORK/smali" -o "$WORK/verified.dex"
python3 "$SOURCE_DIR/generate-patch.py" "$WORK/smali"
# SKIP_NATIVE=1 rebuilds only the Settings patch and keeps the shipped worker binary.
if [ "${SKIP_NATIVE:-0}" != 1 ]; then
    NDK="${ANDROID_NDK_HOME:-$SDK/ndk/28.2.13676358}"
    CXX="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android35-clang++"
    "$CXX" -std=c++17 -Wall -Wextra -Os -static-libstdc++ -fPIE -pie -Wl,-z,relro,-z,now -Wl,--strip-all "$SOURCE_DIR/native/worker.cpp" -ldl -o "$WORK/unica-troubleshooting"
    DEST="$SOURCE_DIR/../system/bin/unica-troubleshooting"
    if [[ -e "$DEST" ]] && ! cmp -s "$WORK/unica-troubleshooting" "$DEST"; then cp -a "$DEST" "$DEST.bak.$(date +%Y%m%d_%H%M%S)"; fi
    install -m 0755 "$WORK/unica-troubleshooting" "$DEST"
fi
printf 'Troubleshooting compiler output: %s\n' "$WORK"
