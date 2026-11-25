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
    _wifi_tmp="$(mktemp -d "$TMP_DIR/wifi-mosey.XXXXXX")" || return 1
    mkdir -p "$_wifi_tmp/base" "$_wifi_tmp/stage"
    ln -s "$SRC_DIR/unica/mods/rezoss/ksu-next" "$_wifi_tmp/ksu-next"
    python3 "$_WIFI_MOSEY_DIR/prepare-zip.py" --zip "${_wifi_zips[0]}" --boot "$WORK_DIR/kernel/boot.img" --base "$_WIFI_MOSEY_DIR/wondertap" --out "$_wifi_tmp/base" || return 1
    cp "$_WIFI_MOSEY_DIR/wondertap/abi.py" "$_WIFI_MOSEY_DIR/wondertap/prepare.py" "$_wifi_tmp/base/"
    python3 "$_wifi_tmp/base/prepare.py" --base "$_wifi_tmp/base" --work "$WORK_DIR" --stage "$_wifi_tmp/stage" --backup "$SRC_DIR/out/archived/wondertap-rom-stock" || return 1
    for _wifi_file in qca_cld3_kiwi_v2.ko s23u_wonder_provider.ko wonder.ko modules.dep modules.load modules.alias modules.softdep; do
        ADD_TO_WORK_DIR "$_wifi_tmp/stage" vendor_dlkm "lib/modules/$_wifi_file" 0 0 644 "u:object_r:vendor_file:s0" || return 1
    done
    LOGW 'Experimental Wi-Fi drivers installed; runtime operation remains unverified'
elif [[ "$REZOSS_ENABLE_WONDERTAP_TEST" != false ]]; then
    LOGE 'REZOSS_ENABLE_WONDERTAP_TEST must be true or false'; return 1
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
unset _WIFI_MOSEY_DIR _wifi_ver _wifi_zips _wifi_tmp _wifi_file _wifi_allowlist _wifi_asset
