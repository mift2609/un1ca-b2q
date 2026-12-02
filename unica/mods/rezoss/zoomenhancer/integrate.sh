# SPDX-License-Identifier: GPL-3.0-or-later
# Sourced by rezoss/customize.sh after genvideo/integrate.sh.
# Zoom enhancer for dm3q: S26U One UI 9.5 Gallery feature + PhotoRemasterService 9.5,
# Samsung cloud first, UN1CA AI backend (qwen app ImageProvider) on failure.
if [[ -f "$MODPATH/zoomenhancer/disable" || "${UNICA_ENABLE_ZOOM_ENHANCER:-true}" != "true" ]]; then
    LOG "- Zoom enhancer disabled"
    return 0
fi
if [[ "$TARGET_CODENAME" != "dm3q" ]]; then
    return 0
fi

_REZOSS_INTEGRATE_ZOOM_ENHANCER()
{
    local root="$MODPATH/zoomenhancer" gallery="system/priv-app/SamsungGallery2018/SamsungGallery2018.apk"
    local decoded="$APKTOOL_DIR/system/priv-app/SamsungGallery2018/SamsungGallery2018.apk"
    local ff="$WORK_DIR/system/system/etc/floating_feature.xml" patch file expected midas token

    # The patches target the S26U 9.5 Gallery that genvideo stages and decodes.
    if [[ ! -d "$decoded" ]]; then
        LOGE "Zoom enhancer requires the genvideo S26U 9.5 Gallery decode (enable genvideo first)"
        return 1
    fi
    [[ ! -d "$decoded/smali_classes6" ]] || { LOGE "Gallery classes6 slot is already used"; return 1; }

    for expected in \
        "system/priv-app/PhotoRemasterService/PhotoRemasterService.apk:c7d8e57efbc8c5ef971efc1fe730875e5633a7469feb69c66bcead399b30eac8" \
        "system/lib64/libRemasterEngine.camera.samsung.so:b3af22ab7fc8df72cd6a5822e912835a39519d7a3e59da7a50043d710bfc8025" \
        "system/lib64/libArtifactDetector_v1.camera.samsung.so:f65891c9439452893c70ba3dfc9d8229ea8c7bce68e5f0ef9d51c646a763dd03"; do
        file="$root/payload/${expected%%:*}"
        if [[ -f "$file" ]]; then
            [[ "$(sha256sum "$file" | cut -d ' ' -f 1)" == "${expected#*:}" ]] || { LOGE "Zoom enhancer payload hash mismatch: ${expected%%:*}"; return 1; }
        elif [[ -f "$file.00" ]]; then
            [[ "$(cat "$file".[0-9][0-9] | sha256sum | cut -d ' ' -f 1)" == "${expected#*:}" ]] || { LOGE "Zoom enhancer split payload hash mismatch: ${expected%%:*}"; return 1; }
        else
            LOGE "Zoom enhancer payload missing: ${expected%%:*}"
            return 1
        fi
    done

    LOG "- Adding Zoom enhancer (Gallery hooks, PRS 9.5, S26U RemasterEngine, ArtifactDetector stub)"
    for patch in "$root/SamsungGallery2018.apk/"*.patch; do
        LC_ALL=C patch --dry-run --batch --fuzz=0 -p1 -d "$decoded" < "$patch" > /dev/null || { LOGE "Zoom enhancer patch does not apply: $(basename "$patch")"; return 1; }
        APPLY_PATCH system "$gallery" "$patch" || return 1
    done

    # PRS 9.5 routes Zoom enhancer (ZGSR) to Samsung cloud; same Samsung platform signature as 9.0.
    ADD_TO_WORK_DIR "$root/payload" system "system/priv-app/PhotoRemasterService/PhotoRemasterService.apk" 0 0 644 "u:object_r:system_file:s0" || return 1
    # 9.5 calls set/resetMidasConfig (missing in the 9.0 lib); S26U lib is a JNI superset.
    ADD_TO_WORK_DIR "$root/payload" system "system/lib64/libRemasterEngine.camera.samsung.so" 0 0 644 "u:object_r:system_lib_file:s0" || return 1
    # dm3q has no artifact-detector model; the stock lib aborts in cv::resize under PRS 9.5.
    ADD_TO_WORK_DIR "$root/payload" system "system/lib64/libArtifactDetector_v1.camera.samsung.so" 0 0 644 "u:object_r:system_lib_file:s0" || return 1

    # REMASTER_V5 enables the cloud estimators; they are activated only when named in CONFIG_MIDAS.
    SET_FLOATING_FEATURE_CONFIG "SEC_FLOATING_FEATURE_SAIV_CONFIG_AI_REVITAL_VERSION" "1.9,5" || return 1
    midas=$(sed -n 's|.*<SEC_FLOATING_FEATURE_SAIV_CONFIG_MIDAS>\(.*\)</SEC_FLOATING_FEATURE_SAIV_CONFIG_MIDAS>.*|\1|p' "$ff" | head -n 1)
    [[ -n "$midas" ]] || { LOGE "SAIV_CONFIG_MIDAS missing from floating_feature.xml"; return 1; }
    for token in UPSCALE_CAMERA_ZOOM CLOUD_SD CLOUD_DIT; do
        [[ ",$midas," == *",$token,"* ]] || midas+=",$token"
    done
    SET_FLOATING_FEATURE_CONFIG "SEC_FLOATING_FEATURE_SAIV_CONFIG_MIDAS" "$midas" || return 1
}
_REZOSS_INTEGRATE_ZOOM_ENHANCER || return 1
unset -f _REZOSS_INTEGRATE_ZOOM_ENHANCER
