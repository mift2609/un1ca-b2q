#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Regenerate 0003 (additions-only smali_classes6 helper) from helper/src. Maintainer tool;
# the ROM build applies the committed patch and needs no Java toolchain.
# Usage: source buildenv.sh dm3q; unica/mods/rezoss/zoomenhancer/helper/build_patch.sh
set -euo pipefail
ROOT=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
REPO=$(git -C "$ROOT" rev-parse --show-toplevel)
SDK=${ANDROID_HOME:-$HOME/Android/Sdk}
OUT="$ROOT/../SamsungGallery2018.apk/0003-Add-Zoom-enhancer-helper-classes.patch"
WORK=$(mktemp -d /tmp/unica-zoom-helper.XXXXXX)
trap 'rm -rf "$WORK"' EXIT
mkdir -p "$WORK/classes" "$WORK/dex"
javac --release 8 -Xlint:-options -classpath "$SDK/platforms/android-35/android.jar" -d "$WORK/classes" "$ROOT"/src/com/rezoss/zoomspoof/*.java
mapfile -t FILES < <(find "$WORK/classes" -name '*.class' -print | sort)
"$SDK/build-tools/37.0.0/d8" --release --min-api 30 --lib "$SDK/platforms/android-35/android.jar" --output "$WORK/dex" "${FILES[@]}"
java -Xmx1G -cp "$REPO/out/tools/bin/apktool.jar" com.android.tools.smali.baksmali.Main disassemble -o "$WORK/smali" "$WORK/dex/classes.dex"
python3 - "$WORK/smali" "$OUT" <<'PY'
from pathlib import Path
import sys
root = Path(sys.argv[1])
with Path(sys.argv[2]).open('w') as out:
    for p in sorted(root.rglob('*.smali')):
        rel = p.relative_to(root)
        assert str(rel).startswith('com/rezoss/zoomspoof/'), rel
        lines = p.read_text().splitlines()
        out.write('--- /dev/null\n+++ b/smali_classes6/' + str(rel) + '\n@@ -0,0 +1,' + str(len(lines)) + ' @@\n')
        out.writelines('+' + line + '\n' for line in lines)
PY
echo "Wrote $OUT"
