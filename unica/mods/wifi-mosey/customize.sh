SKIPUNZIP=1
# Copyright (c) 2026 Rezoss
# SPDX-License-Identifier: GPL-3.0-or-later
[[ "$TARGET_CODENAME" == "dm3q" ]] || return 0
_WIFI_MOSEY_DIR="$SRC_DIR/unica/mods/wifi-mosey"
if [[ "${REZOSS_ENABLE_WONDERTAP_TEST:-true}" == true ]]; then
    _wifi_ver="$(sed -n 's/^kernel=//p' "$SRC_DIR/unica/mods/rezoss/ksu-next/version" | tr -d '\r')"
    _wifi_ver="${_wifi_ver#5.15.}"
    [[ "$_wifi_ver" =~ ^[0-9]+$ ]] || { LOGE 'Invalid cached kernel version'; return 1; }
    _wifi_asset="$(sed -n 's/^kernel_asset=//p' "$SRC_DIR/unica/mods/rezoss/ksu-next/version" | tr -d '\r')"
    if [[ -n "$_wifi_asset" ]]; then
        [[ "$_wifi_asset" == "${_wifi_asset##*/}" && "$_wifi_asset" == common-5.15."$_wifi_ver"-*.zip && -f "$SRC_DIR/unica/mods/rezoss/ksu-next/$_wifi_asset" ]] || { LOGE 'Invalid selected kernel asset'; return 1; }
        _wifi_zips=("$SRC_DIR/unica/mods/rezoss/ksu-next/$_wifi_asset")
    else
        mapfile -t _wifi_zips < <(find "$SRC_DIR/unica/mods/rezoss/ksu-next" -maxdepth 1 -type f -name "common-5.15.${_wifi_ver}-*.zip" | sort)
    fi
    [[ ${#_wifi_zips[@]} == 1 ]] || { LOGE 'Expected one selected kernel ZIP'; return 1; }
    unzip -p "${_wifi_zips[0]}" driver/manifest.json | python3 -c 'import json,sys; sys.exit(0 if json.load(sys.stdin).get("default_wowlan_config") is True else 1)' \
        || LOGW 'Kernel ZIP lacks default_wowlan_config; Wi-Fi will disconnect on every system suspend'
    _wifi_tmp="$(mktemp -d "$TMP_DIR/wifi-mosey.XXXXXX")" || return 1
    mkdir -p "$_wifi_tmp/base" "$_wifi_tmp/stage"
    ln -s "$SRC_DIR/unica/mods/rezoss/ksu-next" "$_wifi_tmp/ksu-next"
    python3 "$_WIFI_MOSEY_DIR/prepare-zip.py" --zip "${_wifi_zips[0]}" --boot "$WORK_DIR/kernel/boot.img" --base "$_WIFI_MOSEY_DIR/wondertap" --out "$_wifi_tmp/base" || return 1
    cp "$_WIFI_MOSEY_DIR/wondertap/abi.py" "$_WIFI_MOSEY_DIR/wondertap/prepare.py" "$_wifi_tmp/base/"
    python3 "$_wifi_tmp/base/prepare.py" --base "$_wifi_tmp/base" --work "$WORK_DIR" --stage "$_wifi_tmp/stage" --backup "$SRC_DIR/out/archived/wondertap-rom-stock" || return 1
    # The Mosey stack only loads on the kernel it was built for (symbol CRCs).
    # Keep the stock driver and loader metadata in lib/modules (restored from
    # firmware on incremental builds) and ship the Mosey stack in lib/modules/mosey;
    # vendor_modprobe.sh tries it first and falls back to stock, so custom kernels
    # keep Wi-Fi and lose only Apple sharing. Stock 5.2.1.55D + HMT.2.0 firmware
    # device-tested 2026-11-30.
    python3 "$_WIFI_MOSEY_DIR/wondertap/fallback.py" --stage "$_wifi_tmp/stage" --out "$_wifi_tmp/fallback" || return 1
    _wifi_fw="$(cut -d / -f 1-2 <<< "$TARGET_FIRMWARE")"
    for _wifi_file in qca_cld3_kiwi_v2.ko modules.dep modules.load modules.alias modules.softdep; do
        ADD_TO_WORK_DIR "$_wifi_fw" vendor_dlkm "lib/modules/$_wifi_file" 0 0 644 "u:object_r:vendor_file:s0" || return 1
    done
    for _wifi_file in s23u_wonder_provider.ko wonder.ko; do
        if [[ -e "$WORK_DIR/vendor_dlkm/lib/modules/$_wifi_file" ]]; then
            DELETE_FROM_WORK_DIR vendor_dlkm "lib/modules/$_wifi_file" || return 1
        fi
    done
    for _wifi_file in s23u_wonder_provider.ko qca_cld3_kiwi_v2.ko wonder.ko modules.dep modules.load modules.alias modules.softdep; do
        ADD_TO_WORK_DIR "$_wifi_tmp/fallback" vendor_dlkm "lib/modules/mosey/$_wifi_file" 0 0 644 "u:object_r:vendor_file:s0" || return 1
    done
    ADD_TO_WORK_DIR "$_wifi_tmp/fallback" vendor_dlkm "lib/modules/mosey" 0 0 755 "u:object_r:vendor_file:s0" || return 1
    python3 "$_WIFI_MOSEY_DIR/wondertap/modprobe_fallback.py" "$WORK_DIR/vendor/bin/vendor_modprobe.sh" || return 1
    LOGW 'Experimental Wi-Fi drivers installed with stock driver fallback (check: getprop vendor.wlan.driver.version)'
elif [[ "$REZOSS_ENABLE_WONDERTAP_TEST" != false ]]; then
    LOGE 'REZOSS_ENABLE_WONDERTAP_TEST must be true or false'; return 1
fi
# Wi-Fi 7: stock S23U WLAN.HMT.1.0 firmware does not advertise WMI_SERVICE_11BE.
# S26U One UI 9.5 WLAN.HMT.2.0 firmware does (S26U pairs it with host driver
# 5.2.1.139P; ours is 5.2.1.151T built from source).
# Only amss20.bin + phy_ucode20.elf change; S23U bdwlan.elf* and regdb.bin stay.
# Device-validated 2026-11-27 via KSU test module (80211be + 320 MHz reported).
if [[ "${REZOSS_ENABLE_WIFI7_FIRMWARE:-true}" == true ]]; then
    (cd "$_WIFI_MOSEY_DIR/wifi7-firmware/vendor/firmware/kiwi" && sha256sum --quiet -c ../../../SHA256SUMS) \
        || { LOGE 'Wi-Fi 7 firmware payload hash mismatch'; return 1; }
    [[ -f "$WORK_DIR/vendor/firmware/kiwi/amss20.bin" ]] || { LOGE 'Stock kiwi firmware missing in vendor'; return 1; }
    for _wifi_file in amss20.bin phy_ucode20.elf; do
        ADD_TO_WORK_DIR "$_WIFI_MOSEY_DIR/wifi7-firmware" vendor "firmware/kiwi/$_wifi_file" 0 0 644 "u:object_r:vendor_firmware_file:s0" || return 1
    done
elif [[ "$REZOSS_ENABLE_WIFI7_FIRMWARE" != false ]]; then
    LOGE 'REZOSS_ENABLE_WIFI7_FIRMWARE must be true or false'; return 1
fi
# Both GMS hooks force GMS Nearby flag 45704091 (external provider registry,
# needed for Mosey). The wondertap/PASSTHRU vdev firmware assert
# (cmnos_thread_patch.c:1269) is fixed by the MHI Gen3->Gen2 link-speed clamp in
# s23u_wonder_provider.ko, so either hook needs a kernel ZIP built with
# mhi_link_speed_clamp=true.
_wifi_check_clamp()
{
    [[ "${REZOSS_ENABLE_WONDERTAP_TEST:-true}" == true ]] || return 0
    unzip -p "${_wifi_zips[0]}" driver/manifest.json | python3 -c 'import json,sys; sys.exit(0 if json.load(sys.stdin).get("mhi_link_speed_clamp") is True else 1)' \
        || { LOGE 'Kernel ZIP lacks mhi_link_speed_clamp; Mosey GMS hook would crash WLAN firmware'; return 1; }
}
# ROM framework hook (default): framework.jar Instrumentation.newApplication ->
# io.mesalabs.unica.MoseyGmsHooks, active only in com.google.android.gms and
# .persistent, LSPlant+Dobby backend in /system/lib64/libunica_mosey.so. It never
# loads in com.google.android.gms.unstable (DroidGuard), so Play Integrity keeps
# DEVICE/STRONG. Runtime switch: persist.sys.unica.mosey_gms=false.
# Sources and rebuild: gms-framework-hook/build.py (README.txt there).
if [[ "${REZOSS_ENABLE_MOSEY_GMS_FRAMEWORK_HOOK:-true}" == true ]]; then
    _wifi_check_clamp || return 1
    python3 "$_WIFI_MOSEY_DIR/gms-framework-hook/build.py" --check \
        || { LOGE 'Mosey framework hook payload is stale; run gms-framework-hook/build.py'; return 1; }
    APPLY_PATCH "system" "system/framework/framework.jar" \
        "$_WIFI_MOSEY_DIR/gms-framework-hook/framework.jar/0001-Introduce-MoseyGmsHooks.patch" || return 1
    SMALI_PATCH "system" "system/framework/framework.jar" \
        "smali/android/app/Instrumentation.smali" "replace" \
        'newApplication(Ljava/lang/ClassLoader;Ljava/lang/String;Landroid/content/Context;)Landroid/app/Application;' \
        'return-object p0' \
        '    invoke-static {p3}, Lio/mesalabs/unica/MoseyGmsHooks;->onNewApplication(Landroid/content/Context;)V\n\n    return-object p0' \
        > /dev/null || return 1
    ADD_TO_WORK_DIR "$_WIFI_MOSEY_DIR/gms-framework-hook/payload" "system" "system/lib64/libunica_mosey.so" 0 0 644 "u:object_r:system_lib_file:s0" || return 1
elif [[ "${REZOSS_ENABLE_MOSEY_GMS_FRAMEWORK_HOOK:-true}" != false ]]; then
    LOGE 'REZOSS_ENABLE_MOSEY_GMS_FRAMEWORK_HOOK must be true or false'; return 1
fi
# Legacy LSPosed module (default false). LSPosed injects into every GMS process
# including DroidGuard's com.google.android.gms.unstable, which drops Play
# Integrity to BASIC (device-confirmed 2026-11-28). Kept only as a fallback.
if [[ "${REZOSS_ENABLE_MOSEY_GMS_HOOK:-false}" == true ]]; then
    _wifi_check_clamp || return 1
    [[ "${REZOSS_ENABLE_MOSEY_GMS_FRAMEWORK_HOOK:-true}" == true ]] && \
        LOGW 'Both Mosey GMS hooks enabled; keep the LSPosed module disabled to preserve Play Integrity'
    (cd "$_WIFI_MOSEY_DIR/gms-hook/system/app/MoseyGmsHook" && sha256sum --quiet -c ../../../SHA256SUMS) \
        || { LOGE 'MoseyGmsHook payload hash mismatch'; return 1; }
    ADD_TO_WORK_DIR "$_WIFI_MOSEY_DIR/gms-hook" system app/MoseyGmsHook/MoseyGmsHook.apk 0 0 644 "u:object_r:system_file:s0" || return 1
elif [[ "${REZOSS_ENABLE_MOSEY_GMS_HOOK:-false}" != false ]]; then
    LOGE 'REZOSS_ENABLE_MOSEY_GMS_HOOK must be true or false'; return 1
fi
if [[ "${REZOSS_ENABLE_MOSEY_APPLE_SHARING:-true}" == true ]]; then
    ADD_TO_WORK_DIR "$_WIFI_MOSEY_DIR" system system/etc/default-permissions/default-permissions-com.google.android.mosey.xml 0 0 644 "u:object_r:system_file:s0" || return 1
    ADD_TO_WORK_DIR "$_WIFI_MOSEY_DIR" system system/etc/init/rezoss_mosey_permissions.rc 0 0 644 "u:object_r:system_file:s0" || return 1
    ADD_TO_WORK_DIR "$_WIFI_MOSEY_DIR" system system/etc/unica/rezoss_mosey_permissions.sh 0 2000 755 "u:object_r:system_file:s0" || return 1
    _wifi_allowlist="$WORK_DIR/system/system/etc/sysconfig/allowed-system-preload-apps.xml"
    [[ -f "$_wifi_allowlist" && "$(grep -c '^[[:space:]]*</config>[[:space:]]*$' "$_wifi_allowlist")" == 1 ]] || { LOGE 'Missing or invalid Samsung preload allowlist'; return 1; }
    if ! grep -q 'package="com.google.android.mosey"' "$_wifi_allowlist"; then
        sed -i '/^[[:space:]]*<\/config>[[:space:]]*$/i\    <allowed-system-preload package="com.google.android.mosey"/>' "$_wifi_allowlist" || return 1
    fi
    ADD_TO_WORK_DIR "m3qxxx" system_ext priv-app/MoseyApp 0 0 755 "u:object_r:system_file:s0" || return 1
    ADD_TO_WORK_DIR "m3qxxx" system_ext bin/mosey_server 0 1000 755 "u:object_r:mosey_server_exec:s0" || return 1
    ADD_TO_WORK_DIR "m3qxxx" system_ext lib64/libmosey_daemon_ffi.so 0 0 644 "u:object_r:system_lib_file:s0" || return 1
    for _wifi_file in init/mosey.rc vintf/manifest/manifest_mosey.xml default-permissions/default-permissions-com.google.android.mosey.xml permissions/privapp-permissions-com.google.android.mosey.xml sysconfig/preinstalled-packages-com.google.android.mosey.xml; do
        ADD_TO_WORK_DIR "m3qxxx" system_ext "etc/$_wifi_file" 0 0 644 "u:object_r:system_file:s0" || return 1
    done
elif [[ "${REZOSS_ENABLE_MOSEY_APPLE_SHARING}" == false ]]; then
    DELETE_FROM_WORK_DIR system system/etc/default-permissions/default-permissions-com.google.android.mosey.xml
    DELETE_FROM_WORK_DIR system system/etc/init/rezoss_mosey_permissions.rc
    DELETE_FROM_WORK_DIR system system/etc/unica/rezoss_mosey_permissions.sh
    DELETE_FROM_WORK_DIR system_ext priv-app/MoseyApp
else
    LOGE 'REZOSS_ENABLE_MOSEY_APPLE_SHARING must be true or false'; return 1
fi
unset -f _wifi_check_clamp
unset _WIFI_MOSEY_DIR _wifi_ver _wifi_zips _wifi_tmp _wifi_file _wifi_allowlist _wifi_asset _wifi_fw
