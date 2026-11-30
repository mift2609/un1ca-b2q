#!/usr/bin/env bash
# Copyright (c) 2026 Rezoss
# SPDX-License-Identifier: GPL-3.0-or-later
#
# Spatial Core lab: clean-room ISpatialAiService (DA-V2 depth -> 3GDS Gaussian scene) for Recompose.
# Bundles the Depth Anything V2 Small SM8550 DLC and the QAIRT SNPE runtime (HTP V73) into the APK.
# Usage: source buildenv.sh dm3q; experiments/spatialcore-lab/build.sh [OUTPUT_APK]
set -euo pipefail
: "${SRC_DIR:?Source buildenv.sh dm3q before building}"
ROOT=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
SDK=${ANDROID_HOME:-$HOME/Android/Sdk}
TOOLS=$SDK/build-tools/37.0.0
PLATFORM=$SDK/platforms/android-37.0/android.jar
NDK=${ANDROID_NDK:-$SDK/ndk/28.2.13676358}
QAIRT=${QAIRT_SDK_ROOT:-$HOME/.local/share/Qualcomm/AIStack/qairt/2.52.0.261104}
DLC=${DEPTH_DLC:-$SRC_DIR/out/archived/depthanything-v2s-sm8550-20261126/da2s_518_a16w8_sm8550.dlc}
OUTPUT=${1:-$SRC_DIR/out/archived/spatialcore-lab/SpatialCoreLab-$(date +%Y%m%d-%H%M%S).apk}
[[ ! -e "$OUTPUT" ]] || { echo "Output exists; choose a new output path" >&2; exit 1; }
LITE=${SPATIAL_LITE:-0}   # 1 = omit the 59 MB DLC asset (reuses the model already on the phone)
for f in $([[ "$LITE" == 1 ]] || echo "$DLC") "$QAIRT/lib/aarch64-android/libSNPE.so" "$QAIRT/lib/aarch64-android/libSnpeHtpV73Stub.so" \
         "$QAIRT/lib/hexagon-v73/unsigned/libSnpeHtpV73Skel.so"; do
    [[ -f "$f" ]] || { echo "Missing input: $f" >&2; exit 1; }
done

WORK=$(mktemp -d /tmp/spatialcore-lab-build.XXXXXX)
echo "Build workspace: $WORK"
mkdir -p "$WORK/classes" "$WORK/dex" "$WORK/lib/arm64-v8a" "$WORK/assets/models"

"$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android35-clang" -O2 -Wall -Werror -fPIC -shared \
    -Wl,-z,max-page-size=16384 -o "$WORK/lib/arm64-v8a/libdepthwall_jni.so" "$ROOT/jni/depthwall_jni.c" -ldl -llog
cp "$QAIRT/lib/aarch64-android/libSNPE.so" "$QAIRT/lib/aarch64-android/libSnpeHtpV73Stub.so" \
   "$QAIRT/lib/hexagon-v73/unsigned/libSnpeHtpV73Skel.so" "$WORK/lib/arm64-v8a/"
[[ "$LITE" == 1 ]] || cp "$DLC" "$WORK/assets/models/da2s_518_a16w8_sm8550.dlc"

javac -source 8 -target 8 -Xlint:-options -classpath "$PLATFORM" -d "$WORK/classes" $(find "$ROOT/src" -name "*.java")
jar cf "$WORK/classes.jar" -C "$WORK/classes" .
"$TOOLS/d8" --min-api 35 --lib "$PLATFORM" --output "$WORK/dex" "$WORK/classes.jar"
"$TOOLS/aapt2" link --manifest "$ROOT/AndroidManifest.xml" -I "$PLATFORM" -o "$WORK/base.apk"
python3 - "$WORK" <<'PY'
from pathlib import Path
import sys, zipfile
work = Path(sys.argv[1])
with zipfile.ZipFile(work/'base.apk', 'a') as z:
    z.write(work/'dex/classes.dex', 'classes.dex', zipfile.ZIP_DEFLATED)
    for p in sorted((work/'lib').rglob('*.so')):
        z.write(p, p.relative_to(work).as_posix(), zipfile.ZIP_DEFLATED)
    # AssetManager.openFd needs the model stored (uncompressed).
    for p in sorted((work/'assets').rglob('*')):
        if p.is_file(): z.write(p, p.relative_to(work).as_posix(), zipfile.ZIP_STORED)
PY
"$TOOLS/zipalign" -P 16 -f 4 "$WORK/base.apk" "$WORK/aligned.apk"
"$TOOLS/apksigner" sign --key "$SRC_DIR/security/aosp_testkey.pk8" \
    --cert "$SRC_DIR/security/aosp_testkey.x509.pem" --out "$WORK/signed.apk" "$WORK/aligned.apk"
"$TOOLS/apksigner" verify "$WORK/signed.apk"
mkdir -p "$(dirname -- "$OUTPUT")"
python3 - "$WORK/signed.apk" "$OUTPUT" <<'PY'
import shutil, sys
with open(sys.argv[1], 'rb') as s, open(sys.argv[2], 'xb') as d: shutil.copyfileobj(s, d, 1 << 20)
PY
sha256sum "$OUTPUT"
echo "Built $OUTPUT (work dir kept: $WORK)"
