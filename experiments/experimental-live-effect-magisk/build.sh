#!/usr/bin/env bash
# Copyright (c) 2026 Rezoss
# SPDX-License-Identifier: GPL-3.0-or-later
set -euo pipefail
: "${SRC_DIR:?Source buildenv.sh dm3q before building}"
ROOT=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
APK=${1:-$SRC_DIR/out/archived/liveeffect-lab-20261125/ExperimentalLiveEffect-0.2.5-wallpaper-only.apk}
OUTPUT=${2:-$SRC_DIR/out/archived/liveeffect-lab-20261125/Experimental-Live-Effect-Test-v0.1-wallpaper-only.zip}
[[ -s "$APK" ]] || { echo "Missing test APK: $APK" >&2; exit 1; }
[[ ! -e "$OUTPUT" ]] || { echo "Output exists; choose a new output path" >&2; exit 1; }
WORK=$(mktemp -d /tmp/experimental-live-effect-module.XXXXXX)
mkdir -p "$WORK/module/system/app/ExperimentalLiveEffect"
cp "$ROOT/module/module.prop" "$ROOT/module/customize.sh" "$WORK/module/"
cp "$APK" "$WORK/module/system/app/ExperimentalLiveEffect/ExperimentalLiveEffect.apk"
(
    cd "$WORK/module"
    sha256sum system/app/ExperimentalLiveEffect/ExperimentalLiveEffect.apk > payload.sha256
    zip -qr "$WORK/module.zip" .
)
mkdir -p "$(dirname -- "$OUTPUT")"
python3 - "$WORK/module.zip" "$OUTPUT" <<'PY'
import shutil, sys
with open(sys.argv[1], 'rb') as source, open(sys.argv[2], 'xb') as destination:
    shutil.copyfileobj(source, destination, 1024 * 1024)
PY
unzip -tq "$OUTPUT"
sha256sum "$OUTPUT"
echo "Built isolated Magisk test module. No phone operation performed."
