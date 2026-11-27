#!/system/bin/sh
# Copyright (c) 2026 Rezoss
# SPDX-License-Identifier: GPL-3.0-or-later
#
# Bind-mount S26U HMT.2.0 Wi-Fi firmware over the S23U stock files before
# vendor init writes cnss fs_ready (which starts the firmware read).
# S23U board data (bdwlan.elf*) is never replaced.
MODDIR=${0%/*}
STATE=/data/adb/wifi7fw-test
LOG=$STATE/boot.log
KIWI=/vendor/firmware/kiwi
mkdir -p "$STATE"
log() { echo "$(date '+%m-%d %H:%M:%S') post-fs-data: $*" >> "$LOG"; }

[ "$(getprop ro.product.vendor.device)" = dm3q ] || { log "not dm3q, skipped"; exit 0; }

# Failsafe: previous attempt never reached service.sh validation.
if [ -f "$STATE/pending" ]; then
    log "FAILSAFE: previous boot did not finish validation; module disabled, stock firmware this boot"
    rm -f "$STATE/pending"
    touch "$MODDIR/disable"
    exit 0
fi

FILES="amss20.bin phy_ucode20.elf"
[ -f "$STATE/swap_regdb" ] && FILES="$FILES regdb.bin"

# Verify payload before touching anything.
( cd "$MODDIR/firmware" && sha256sum -c "$MODDIR/firmware.sha256" ) >> "$LOG" 2>&1 || {
    log "payload hash mismatch; nothing mounted"; exit 0; }

touch "$STATE/pending"
for f in $FILES; do
    [ -f "$KIWI/$f" ] || { log "missing stock $KIWI/$f"; continue; }
    chcon u:object_r:vendor_firmware_file:s0 "$MODDIR/firmware/$f"
    chmod 0644 "$MODDIR/firmware/$f"
    if mount -o bind "$MODDIR/firmware/$f" "$KIWI/$f"; then
        log "mounted $f ($(sha256sum "$KIWI/$f" | cut -c1-16))"
    else
        log "bind mount FAILED for $f"
    fi
done
exit 0
