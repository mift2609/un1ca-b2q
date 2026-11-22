#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Fake key/storage/network tests in a temporary phone process. No install or API generation.
set -euo pipefail
ROOT=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
REPO=$(git -C "$ROOT" rev-parse --show-toplevel)
OUTPUT=${1:?Output directory required}
SDK=${ANDROID_HOME:-$HOME/Android/Sdk}
ADB=${ADB:-/mnt/c/platform-tools/adb.exe}
bash "$ROOT/build.sh" "$OUTPUT"
WORK=$(cat "$OUTPUT/build-workdir.txt")
mkdir -p "$WORK/test-src/io/mesalabs/rezoss/qwen" "$WORK/test-classes" "$WORK/test-dex"
cp "$ROOT/tests/FakeVideoSettingsStore.java.txt" "$WORK/test-src/io/mesalabs/rezoss/qwen/VideoSettingsStore.java"
javac --release 8 -Xlint:-options \
    -classpath "$SDK/platforms/android-37.0/android.jar:$WORK/stubs.jar:$WORK/helper-classes" \
    -d "$WORK/test-classes" "$WORK/test-src/io/mesalabs/rezoss/qwen/VideoSettingsStore.java" \
    "$REPO/unica/mods/rezoss/qwen-llm/app/java/io/mesalabs/rezoss/qwen/OmniVideoRequest.java" \
    "$REPO/unica/mods/rezoss/qwen-llm/app/java/io/mesalabs/rezoss/qwen/VideoProvider.java" \
    "$ROOT/tests/OmniSchemaSmoke.java" "$ROOT/tests/SamsungRouteSmoke.java"
mapfile -t CLASSES < <(find "$WORK/helper-classes" "$WORK/test-classes" -name '*.class' -print)
"$SDK/build-tools/37.0.0/d8" --min-api 30 --lib "$SDK/platforms/android-37.0/android.jar" \
    --classpath "$WORK/stubs.jar" --output "$WORK/test-dex" "${CLASSES[@]}"
STAMP=$(date +%s)
REMOTE="/data/local/tmp/unica-omni-validation-$STAMP.dex"
"$ADB" push "$WORK/test-dex/classes.dex" "$REMOTE"
CP="$REMOTE:/system/priv-app/PhotoEditor_AIFull/PhotoEditor_AIFull.apk"
"$ADB" shell "CLASSPATH=$CP app_process /system/bin io.mesalabs.rezoss.qwen.OmniSchemaSmoke" | tee "$OUTPUT/omni-schema-tests.txt"
"$ADB" shell "CLASSPATH=$CP app_process /system/bin SamsungRouteSmoke" | tee "$OUTPUT/samsung-route-tests.txt"
grep -q 'ALL OMNI CHECKS PASSED' "$OUTPUT/omni-schema-tests.txt"
grep -q 'ALL SAMSUNG ROUTING CHECKS PASSED' "$OUTPUT/samsung-route-tests.txt"
