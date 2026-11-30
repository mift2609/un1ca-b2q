#!/system/bin/sh
# Copyright (c) 2026 Rezoss
# SPDX-License-Identifier: GPL-3.0-or-later
#
# Make sure the stock driver is the one running, then record whether it works
# with the ROM HMT.2.0 firmware. Wi-Fi not coming up -> module disables itself.
MODDIR=${0%/*}
STATE=/data/adb/wlanfb-test
LOG=$STATE/boot.log
RES=$STATE/result.txt
log() { echo "$(date '+%m-%d %H:%M:%S') service: $*" >> "$LOG"; }
drv() { getprop vendor.wlan.driver.version; }
wait_wifi() {   # $1 = tries (3 s each)
    i=0
    while [ $i -lt "$1" ]; do
        if [ "$(getprop wlan.driver.status)" = ok ] && [ -d /sys/class/net/wlan0 ]; then return 0; fi
        sleep 3; i=$((i + 1))
    done
    return 1
}

[ -f "$STATE/pending" ] || exit 0
until [ "$(getprop sys.boot_completed)" = 1 ]; do sleep 2; done
wait_wifi 40
log "driver after boot: $(drv)"

swapped=none
case "$(drv)" in
5.2.1.55D*) swapped=boot ;;
*)
    log "ROM driver still loaded; runtime swap"
    cmd wifi set-wifi-enabled disabled
    i=0; while [ -d /sys/class/net/wlan0 ] && [ $i -lt 20 ]; do sleep 1; i=$((i + 1)); done
    rmmod wonder >> "$LOG" 2>&1
    if rmmod qca_cld3_kiwi_v2 >> "$LOG" 2>&1; then
        if insmod "$MODDIR/stock/qca_cld3_kiwi_v2.ko" >> "$LOG" 2>&1; then
            swapped=runtime
        else
            log "insmod stock FAILED; reloading ROM driver"
            umount /vendor_dlkm/lib/modules/qca_cld3_kiwi_v2.ko 2>/dev/null
            modprobe -d /vendor_dlkm/lib/modules -a qca_cld3_kiwi_v2 wonder >> "$LOG" 2>&1
        fi
    else
        log "rmmod ROM driver FAILED"
    fi
    cmd wifi set-wifi-enabled enabled
    ;;
esac

ok=0; wait_wifi 60 && ok=1
sleep 15
{
    echo "=== $(date) ok=$ok swapped=$swapped driver=$(drv)"
    echo "--- modules"
    lsmod | grep -E "^(qca_cld3|wonder|s23u_wonder|cnss2|cfg80211) "
    echo "--- firmware"
    sha256sum /vendor/firmware/kiwi/amss20.bin /vendor/firmware/kiwi/phy_ucode20.elf
    echo "--- kernel log"
    grep -aE "fw_build_id|Target does not support 11BE|FW_ASSERT|Asserted|[Ff]irmware crash|FW_DOWN|recovery reason|disagrees about version|Unknown symbol|calibration|Calibration|MHI link speed|Driver Version" /proc/ap_klog | tail -60
    echo "--- framework"
    cmd wifi get-device-wiphy-capabilities wlan0 2>&1
    cmd wifi status 2>&1 | head -6
    dumpsys wifi | grep -E "Driver Version|Firmware Version" | head -3
} > "$RES" 2>&1

if [ $ok = 1 ] && [ $swapped != none ]; then
    log "Wi-Fi up on $(drv) (swap=$swapped); result in $RES"
else
    log "FAILED (ok=$ok swap=$swapped driver=$(drv)); disabling module. See $RES"
    touch "$MODDIR/disable"
fi
rm -f "$STATE/pending"
