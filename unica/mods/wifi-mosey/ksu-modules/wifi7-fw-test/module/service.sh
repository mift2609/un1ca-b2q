#!/system/bin/sh
# Copyright (c) 2026 Rezoss
# SPDX-License-Identifier: GPL-3.0-or-later
#
# Validate the swapped firmware after boot and record the Wi-Fi 7 evidence.
# Wi-Fi not coming up -> module disables itself (stock firmware next boot).
MODDIR=${0%/*}
STATE=/data/adb/wifi7fw-test
LOG=$STATE/boot.log
RES=$STATE/result.txt
log() { echo "$(date '+%m-%d %H:%M:%S') service: $*" >> "$LOG"; }

[ -f "$STATE/pending" ] || exit 0

until [ "$(getprop sys.boot_completed)" = 1 ]; do sleep 2; done

ok=0 i=0
while [ $i -lt 60 ]; do   # up to ~180 s for the driver to settle
    if [ "$(getprop wlan.driver.status)" = ok ] && [ -d /sys/class/net/wlan0 ]; then ok=1; break; fi
    sleep 3; i=$((i + 1))
done
sleep 10

{
    echo "=== $(date) ok=$ok"
    echo "--- mounted firmware"
    grep " /vendor/firmware/kiwi/" /proc/self/mountinfo
    sha256sum /vendor/firmware/kiwi/amss20.bin /vendor/firmware/kiwi/phy_ucode20.elf /vendor/firmware/kiwi/regdb.bin
    echo "--- boot log (driver init)"
    grep -aE "fw_build_id|Board version|Target does not support 11BE|ext_eht|11BE|EHT|FW_ASSERT|[Ff]irmware crash|fw down|FW_DOWN|RECOVERY|recovery reason|Direct firmware load for kiwi|calibration|Calibration" /proc/ap_klog | grep -av "hdd_set_channel_width" | head -80
    echo "--- framework"
    cmd wifi get-device-wiphy-capabilities wlan0 2>&1
    cmd wifi status 2>&1 | head -5
    dumpsys wifi | grep -E "wifi_wiphy_11be_supported|Driver Version|Firmware Version" | head -5
} > "$RES" 2>&1

if [ $ok = 1 ]; then
    log "Wi-Fi up; result in $RES ($(grep -c 'Target does not support 11BE' "$RES") 'no 11BE' lines)"
else
    log "Wi-Fi did NOT come up; disabling module (stock firmware next boot). See $RES"
    touch "$MODDIR/disable"
fi
rm -f "$STATE/pending"
