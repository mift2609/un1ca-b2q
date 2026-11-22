#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Compile helper classes into an additions-only smali patch; no Samsung stubs ship.
set -euo pipefail
ROOT=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
REPO=$(git -C "$ROOT" rev-parse --show-toplevel)
SDK=${ANDROID_HOME:-$HOME/Android/Sdk}
OUTPUT=${1:?Output directory required}
mkdir -p "$OUTPUT"
WORK=$(mktemp -d /tmp/unica-video-bridge.XXXXXX)
printf '%s\n' "$WORK" > "$OUTPUT/build-workdir.txt"
python3 "$ROOT/compile_stubs.py" "$WORK/stubs"
mkdir -p "$WORK/stub-classes" "$WORK/helper-classes" "$WORK/dex"
mapfile -t FILES < <(find "$WORK/stubs" -name '*.java' -print | sort)
javac --release 8 -Xlint:-options -classpath "$SDK/platforms/android-37.0/android.jar" -d "$WORK/stub-classes" "${FILES[@]}"
jar cf "$WORK/stubs.jar" -C "$WORK/stub-classes" .
mapfile -t FILES < <(find "$ROOT/src" -name '*.java' -print | sort)
javac --release 8 -Xlint:-options -classpath "$SDK/platforms/android-37.0/android.jar:$WORK/stubs.jar" -d "$WORK/helper-classes" "${FILES[@]}"
mapfile -t FILES < <(find "$WORK/helper-classes" -name '*.class' -print | sort)
"$SDK/build-tools/37.0.0/d8" --min-api 30 --lib "$SDK/platforms/android-37.0/android.jar" --classpath "$WORK/stubs.jar" --output "$WORK/dex" "${FILES[@]}"
java -Xmx1G -cp "$REPO/out/tools/bin/apktool.jar" com.android.tools.smali.baksmali.Main disassemble --debug-info false --use-locals --sequential-labels -j 1 -o "$WORK/smali" "$WORK/dex/classes.dex"
python3 - "$WORK/smali" "$OUTPUT/0006-Add-ROM-video-bridge-helper.patch" <<'PY'
from pathlib import Path
import sys
root=Path(sys.argv[1])
with Path(sys.argv[2]).open('w') as output:
    for p in sorted(root.rglob('*.smali')):
        relative=p.relative_to(root)
        # D8 emits lambda metadata. Relocate that annotation into our namespace
        # so it cannot duplicate a Samsung/R8 annotation in another dex.
        if str(relative)=='com/android/tools/r8/annotations/LambdaMethod.smali':
            relative=Path('com/unica/genvideo/LambdaMethod.smali')
        assert str(relative).startswith('com/unica/genvideo/'),relative
        lines=p.read_text().replace('Lcom/android/tools/r8/annotations/LambdaMethod;',
            'Lcom/unica/genvideo/LambdaMethod;').splitlines()
        output.write('--- /dev/null\n+++ b/smali_classes7/'+str(relative)+'\n@@ -0,0 +1,'+str(len(lines))+' @@\n')
        output.writelines('+'+line+'\n' for line in lines)
PY
NDK=${ANDROID_NDK_HOME:-$SDK/ndk/28.2.13676358}
"$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android30-clang" \
    -shared -fPIC -O2 -Wall -Wextra -Werror -Wl,-z,max-page-size=16384 \
    "$ROOT/../compat/native/unica_sum_compat.c" -llog -o "$OUTPUT/libunica_sum_compat.so"
