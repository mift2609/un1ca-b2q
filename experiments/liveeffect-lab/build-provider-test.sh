#!/usr/bin/env bash
# Copyright (c) 2026 Rezoss
# SPDX-License-Identifier: GPL-3.0-or-later
set -euo pipefail
: "${SRC_DIR:?Source buildenv.sh dm3q before building}"
ROOT=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
SDK=${ANDROID_HOME:-$HOME/Android/Sdk}
TOOLS=$SDK/build-tools/37.0.0
CORE=${1:-$SRC_DIR/out/archived/spatialai-country-20261125/SpatialCore-9.5.06.1-950601300.apk}
SPRITE=${2:-/mnt/d/s26u95/beta1/filesystems/system/system/priv-app/SpriteWallpaper/SpriteWallpaper.apk}
OUTPUT=${3:-$SRC_DIR/out/archived/liveeffect-lab-20261126/LiveEffectLab-0.3.0-spatial-provider.apk}
[[ -f "$CORE" && -f "$SPRITE" ]] || { echo "Pinned Spatial Core or SpriteWallpaper donor is missing" >&2; exit 1; }
[[ ! -e "$OUTPUT" ]] || { echo "Output exists; choose a new output path" >&2; exit 1; }
WORK=$(mktemp -d /tmp/liveeffect-lab-provider.XXXXXX)
echo "Build workspace: $WORK"
mkdir -p "$WORK/classes" "$WORK/dex" "$WORK/payload"
python3 "$ROOT/prepare_payload.py" "$CORE" "$SPRITE" "$WORK/payload"
javac -source 8 -target 8 -Xlint:-options -classpath "$SDK/platforms/android-37.0/android.jar" \
    -d "$WORK/classes" "$ROOT"/src/io/mesalabs/liveeffectlab/*.java
jar cf "$WORK/classes.jar" -C "$WORK/classes" .
"$TOOLS/d8" --min-api 35 --lib "$SDK/platforms/android-37.0/android.jar" \
    --output "$WORK/dex" "$WORK/classes.jar"
"$TOOLS/aapt2" compile --dir "$ROOT/res" -o "$WORK/resources.zip"
"$TOOLS/aapt2" link --auto-add-overlay --manifest "$ROOT/AndroidManifest.xml" \
    -I "$SDK/platforms/android-37.0/android.jar" -R "$WORK/resources.zip" \
    -o "$WORK/base.apk"
python3 - "$WORK" <<'PY'
from pathlib import Path
import sys, zipfile
work = Path(sys.argv[1])
with zipfile.ZipFile(work/'base.apk', 'a', zipfile.ZIP_STORED) as archive:
    archive.write(work/'dex/classes.dex', 'classes.dex')
    for path in sorted((work/'payload').rglob('*')):
        if path.is_file():
            name = path.relative_to(work/'payload').as_posix()
            archive.write(path, name if name.startswith(('lib/', 'assets/')) else 'assets/' + name)
PY
"$TOOLS/zipalign" -P 16 -f 4 "$WORK/base.apk" "$WORK/aligned.apk"
"$TOOLS/apksigner" sign --key "$SRC_DIR/security/aosp_testkey.pk8" \
    --cert "$SRC_DIR/security/aosp_testkey.x509.pem" --out "$WORK/signed.apk" "$WORK/aligned.apk"
"$TOOLS/apksigner" verify --verbose "$WORK/signed.apk"
"$TOOLS/zipalign" -c -P 16 4 "$WORK/signed.apk"
unzip -tq "$WORK/signed.apk"
mkdir -p "$(dirname -- "$OUTPUT")"
python3 - "$WORK/signed.apk" "$OUTPUT" <<'PY'
import shutil, sys
with open(sys.argv[1], 'rb') as source, open(sys.argv[2], 'xb') as destination:
    shutil.copyfileobj(source, destination, 1024 * 1024)
PY
sha256sum "$OUTPUT"
echo "Isolated Samsung Spatial Core + One UI 9.5 SpriteWallpaper provider test APK. No system package replacement or wallpaper-setting action is included. Build work retained in $WORK."
