#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
set -euo pipefail
ROOT=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
REPO=$(git -C "$ROOT" rev-parse --show-toplevel)
SDK=${ANDROID_SDK_ROOT:-/home/rezoss79/Android/Sdk}
ANDROID_JAR="$SDK/platforms/android-37.0/android.jar"
BUILD_TOOLS="$SDK/build-tools/37.0.0"
BASELINE=${1:?Usage: build_trial.sh BASELINE_COMPAT_APK OUTPUT_DIRECTORY}
OUTPUT=${2:?Usage: build_trial.sh BASELINE_COMPAT_APK OUTPUT_DIRECTORY}
[ "$(sha256sum "$BASELINE" | cut -d ' ' -f 1)" = 54e95390a2d3ac372c0c74e8a7d87b932393be1008221a48260005ce5601c3df ] || { echo "Unvalidated baseline APK" >&2; exit 1; }
mkdir -p "$OUTPUT"
[ ! -e "$OUTPUT/PhotoEditor-Seedance-signed.apk" ] || { echo "Output already exists; use a new directory" >&2; exit 1; }
WORK=$(mktemp -d /tmp/genvideo-seedance-build.XXXXXX)
printf '%s\n' "$WORK" > "$OUTPUT/build-workdir.txt"
python3 "$ROOT/compile_stubs.py" "$WORK/stubs"
mkdir -p "$WORK/stub-classes" "$WORK/helper-classes" "$WORK/dex"
mapfile -t STUBS < <(find "$WORK/stubs" -name '*.java' -print | sort)
javac --release 8 -classpath "$ANDROID_JAR" -d "$WORK/stub-classes" "${STUBS[@]}"
jar cf "$WORK/stubs.jar" -C "$WORK/stub-classes" .
mapfile -t SOURCES < <(find "$ROOT/src" -name '*.java' -print | sort)
javac --release 8 -classpath "$ANDROID_JAR:$WORK/stubs.jar" -d "$WORK/helper-classes" "${SOURCES[@]}"
mapfile -t CLASSES < <(find "$WORK/helper-classes" -name '*.class' -print | sort)
"$BUILD_TOOLS/d8" --min-api 30 --lib "$ANDROID_JAR" --classpath "$WORK/stubs.jar" --output "$WORK/dex" "${CLASSES[@]}"
# Decode only classes3. Preserve resources and the other baseline dex files.
python3 - "$BASELINE" "$WORK/classes3.original.dex" <<'PY'
from pathlib import Path
import sys, zipfile
with zipfile.ZipFile(sys.argv[1]) as archive:
    assert 'classes7.dex' not in archive.namelist(), 'classes7.dex slot is already used'
    Path(sys.argv[2]).write_bytes(archive.read('classes3.dex'))
PY
java -Xmx2G -cp "$REPO/out/tools/bin/apktool.jar" com.android.tools.smali.baksmali.Main disassemble --debug-info false --use-locals --sequential-labels -j 1 -o "$WORK/decoded/smali_classes3" "$WORK/classes3.original.dex"
PATCH="$ROOT/PhotoEditor_AIFull.apk/0001-Route-Gen-Video-to-Seedance-trial.patch"
patch --dry-run --fuzz=0 -p0 -d "$WORK/decoded" < "$PATCH" | tee "$OUTPUT/patch-dry-run.txt"
patch --fuzz=0 -p0 -d "$WORK/decoded" < "$PATCH"
# Match the original DEX 039 container (this bundled smali maps API 29 to 039).
java -Xmx2G -cp "$REPO/out/tools/bin/apktool.jar" com.android.tools.smali.smali.Main assemble -a 29 -j 1 -o "$WORK/classes3.dex" "$WORK/decoded/smali_classes3"
python3 - "$BASELINE" "$WORK" "$OUTPUT/PhotoEditor-Seedance-unsigned.apk" <<'PY'
from pathlib import Path
import sys, zipfile
work = Path(sys.argv[2])
import struct
original_dex = (work / 'classes3.original.dex').read_bytes()
assembled_dex = (work / 'classes3.dex').read_bytes()
assert assembled_dex[:8] == original_dex[:8] == b'dex\n039\0', 'Unexpected DEX version'
assert struct.unpack_from('<I', assembled_dex, 36)[0] == 112, 'Invalid DEX header size'
with zipfile.ZipFile(sys.argv[1]) as original, zipfile.ZipFile(sys.argv[3], 'w') as output:
    for info in original.infolist():
        if info.filename.startswith('META-INF/') or info.filename == 'classes3.dex':
            continue
        output.writestr(info, original.read(info.filename))
    output.writestr('classes3.dex', (work / 'classes3.dex').read_bytes(), compress_type=zipfile.ZIP_DEFLATED)
    output.writestr('classes7.dex', (work / 'dex/classes.dex').read_bytes(), compress_type=zipfile.ZIP_DEFLATED)
PY
"$BUILD_TOOLS/zipalign" -P 16 -f 4 "$OUTPUT/PhotoEditor-Seedance-unsigned.apk" "$WORK/aligned.apk"
"$BUILD_TOOLS/apksigner" sign --key "$REPO/security/aosp_platform.pk8" --cert "$REPO/security/aosp_platform.x509.pem" --out "$OUTPUT/PhotoEditor-Seedance-signed.apk" "$WORK/aligned.apk"
"$BUILD_TOOLS/apksigner" verify --verbose --print-certs "$OUTPUT/PhotoEditor-Seedance-signed.apk" > "$OUTPUT/signature-verification.txt"
"$BUILD_TOOLS/zipalign" -c -P 16 4 "$OUTPUT/PhotoEditor-Seedance-signed.apk"
sha256sum "$OUTPUT/PhotoEditor-Seedance-signed.apk" | tee "$OUTPUT/apk-sha256.txt"
