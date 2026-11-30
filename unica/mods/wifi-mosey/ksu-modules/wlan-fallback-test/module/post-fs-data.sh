#!/system/bin/sh
# Copyright (c) 2026 Rezoss
# SPDX-License-Identifier: GPL-3.0-or-later
#
# Bind-mount the stock S23U WLAN driver over the ROM Mosey driver. Works only
# if vendor.modprobe has not loaded the driver yet; service.sh swaps at
# runtime otherwise. The ROM HMT.2.0 firmware is left in place on purpose.
MODDIR=${0%/*}
STATE=/data/adb/wlanfb-test
LOG=$STATE/boot.log
KO=/vendor_dlkm/lib/modules/qca_cld3_kiwi_v2.ko
mkdir -p "$STATE"
log() { echo "$(date '+%m-%d %H:%M:%S') post-fs-data: $*" >> "$LOG"; }

[ "$(getprop ro.product.vendor.device)" = dm3q ] || { log "not dm3q, skipped"; exit 0; }

if [ -f "$STATE/pending" ]; then
    log "FAILSAFE: previous boot did not finish validation; module disabled, ROM driver this boot"
    rm -f "$STATE/pending"
    touch "$MODDIR/disable"
    exit 0
fi

( cd "$MODDIR/stock" && sha256sum -c "$MODDIR/stock.sha256" ) >> "$LOG" 2>&1 || {
    log "payload hash mismatch; nothing mounted"; exit 0; }

touch "$STATE/pending"
chcon u:object_r:vendor_file:s0 "$MODDIR/stock/qca_cld3_kiwi_v2.ko"
chmod 0644 "$MODDIR/stock/qca_cld3_kiwi_v2.ko"
if [ -d /sys/module/qca_cld3_kiwi_v2 ]; then
    log "driver already loaded at post-fs-data ($(cat /sys/module/qca_cld3_kiwi_v2/srcversion 2>/dev/null)); service.sh will swap"
fi
if mount -o bind "$MODDIR/stock/qca_cld3_kiwi_v2.ko" "$KO"; then
    log "mounted stock driver ($(sha256sum "$KO" | cut -c1-16))"
else
    log "bind mount FAILED"
fi
exit 0
