#!/usr/bin/env bash
# Copyright (c) 2026 Rezoss
# SPDX-License-Identifier: GPL-3.0-or-later
#
# Build the S23U stock-WLAN-driver fallback test KernelSU module.
# The stock driver comes from the untouched firmware dump and is not tracked in git.
set -Eeuo pipefail
HERE=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
ROOT=$(realpath "$HERE/../../../../..")
SRC=${STOCK_KO:-$ROOT/out/fw/SM-S918B_EUX/vendor_dlkm/lib/modules/qca_cld3_kiwi_v2.ko}
OUT=${1:-$ROOT/out/archived/wlan-fallback-test-module}
WANT=f8448bfedf01b016fc47547f50e09dbc671095abfdec1109ba45773f50e4fcc5
TMP=$(mktemp -d /tmp/wlanfb.XXXXXX); trap 'rm -rf "$TMP"' EXIT
cp -a "$HERE/module/." "$TMP/"
mkdir -p "$TMP/stock" "$TMP/META-INF/com/google/android"
cp "$SRC" "$TMP/stock/qca_cld3_kiwi_v2.ko"
got=$(sha256sum "$TMP/stock/qca_cld3_kiwi_v2.ko" | cut -d' ' -f1)
[[ "$got" == "$WANT" ]] || { echo "Unexpected stock driver hash $got" >&2; exit 1; }
(cd "$TMP/stock" && sha256sum qca_cld3_kiwi_v2.ko) > "$TMP/stock.sha256"
printf '#!/sbin/sh\n# KernelSU installs modules itself; this is only a placeholder.\n' > "$TMP/META-INF/com/google/android/update-binary"
echo '#MAGISK' > "$TMP/META-INF/com/google/android/updater-script"
for s in "$TMP"/*.sh; do bash -n "$s"; done
chmod 0755 "$TMP"/*.sh
mkdir -p "$OUT"
ZIP="$(realpath "$OUT")/S23U-WLAN-Fallback-Test-$(sed -n 's/^version=//p' "$TMP/module.prop").zip"
rm -f "$ZIP"; (cd "$TMP" && zip -qr9 "$ZIP" .)
sha256sum "$ZIP"
