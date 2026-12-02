#!/usr/bin/env bash
# Copyright (c) 2026 Rezoss
# SPDX-License-Identifier: GPL-3.0-or-later
#
# Build the S23U Wi-Fi 7 firmware test KernelSU module.
# Firmware blobs come from the S26U One UI 9.5 dump and are not tracked in git.
set -Eeuo pipefail
HERE=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
SRC=${S26U_KIWI:-/mnt/d/s26u95/beta1/filesystems/vendor/firmware/kiwi}
OUT=${1:-$HERE/../../../../../out/archived/wifi7-fw-test-module}
declare -A WANT=(
  [amss20.bin]=5c59cc85ee693e197d67afa4072ec0de4afc07bb8b5f7926c56b00d6aacd2c22
  [phy_ucode20.elf]=a7ef3252b155babdde281e85ae03c06ca53ba8e4f431ba88c269d2b5482394eb
  [regdb.bin]=
)
TMP=$(mktemp -d /tmp/wifi7fw.XXXXXX); trap 'rm -rf "$TMP"' EXIT
cp -a "$HERE/module/." "$TMP/"
mkdir -p "$TMP/firmware" "$TMP/META-INF/com/google/android"
for f in "${!WANT[@]}"; do
  cp "$SRC/$f" "$TMP/firmware/$f"
  got=$(sha256sum "$TMP/firmware/$f" | cut -d' ' -f1)
  [[ -z "${WANT[$f]}" || "$got" == "${WANT[$f]}" ]] || { echo "Unexpected $f hash $got" >&2; exit 1; }
done
grep -aq 'WLAN.HMT.2.0' "$TMP/firmware/amss20.bin" || { echo 'amss20.bin is not HMT.2.0' >&2; exit 1; }
(cd "$TMP/firmware" && sha256sum amss20.bin phy_ucode20.elf regdb.bin) > "$TMP/firmware.sha256"
printf '#!/sbin/sh\n# KernelSU installs modules itself; this is only a placeholder.\n' > "$TMP/META-INF/com/google/android/update-binary"
echo '#MAGISK' > "$TMP/META-INF/com/google/android/updater-script"
for s in "$TMP"/*.sh; do bash -n "$s"; done
chmod 0755 "$TMP"/*.sh
mkdir -p "$OUT"
ZIP="$(realpath "$OUT")/S23U-WiFi7-FW-Test-$(sed -n 's/^version=//p' "$TMP/module.prop").zip"
rm -f "$ZIP"; (cd "$TMP" && zip -qr9 "$ZIP" .)
sha256sum "$ZIP"
