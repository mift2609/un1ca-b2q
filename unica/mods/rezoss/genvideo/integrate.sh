# SPDX-License-Identifier: GPL-3.0-or-later
# Sourced by rezoss/customize.sh; preserve Samsung cloud authorization.
if [[ -f "$MODPATH/genvideo/disable" || "${UNICA_ENABLE_GEN_VIDEO:-true}" != "true" ]]; then
    LOG "- Gen Video port disabled"
    return 0
fi
if [[ "$TARGET_CODENAME" != "dm3q" ]]; then
    return 0
fi

_REZOSS_INTEGRATE_GEN_VIDEO()
{
    local root="$MODPATH/genvideo" app package decoded config library patch video_build public_list expected
    video_build=$(mktemp -d "$TMP_DIR/genvideo-backend.XXXXXX") || return 1
    bash "$root/backend/build.sh" "$video_build" || return 1
    # build.sh keeps its /tmp work dir for validate.sh; the ROM flow drops it.
    REGISTER_TMP_CLEANUP "$(cat "$video_build/build-workdir.txt")"
    python3 "$root/verify_payload.py" || return 1
    for library in saiv samsungkeystoreutils; do
        [[ -f "$WORK_DIR/system/system/etc/permissions/$library.xml" ]] || {
            LOGE "Gen Video requires the existing $library shared-library registration"
            return 1
        }
    done
    config="$WORK_DIR/system/system/etc/sysconfig/allowed-system-preload-apps.xml"
    [[ -f "$config" ]] || { LOGE "Gen Video requires Samsung's preload allowlist"; return 1; }
    # Do not replace an APK already modified by another mod's decode stack.
    for app in SamsungGallery2018 PhotoEditor_AIFull; do
        decoded="$APKTOOL_DIR/system/priv-app/$app/$app.apk"
        [[ ! -d "$decoded" ]] || { LOGE "Gen Video: $app already decoded; review patch order"; return 1; }
    done
    for package in com.sec.android.gallery3d com.sec.android.mimage.photoretouching; do
        grep -Fq "package=\"$package\"" "$config" || {
            LOGE "Gen Video package missing from preload allowlist: $package"
            return 1
        }
    done
    LOG "- Adding S26U 9.5 Gen Video Gallery / Photo Editor and bundled ARM64 libraries"
    for app in SamsungGallery2018 PhotoEditor_AIFull; do
        ADD_TO_WORK_DIR "$root/payload" system "system/priv-app/$app/$app.apk" 0 0 644 "u:object_r:system_file:s0" || return 1
        DECODE_APK system "system/priv-app/$app/$app.apk" || return 1
        decoded="$APKTOOL_DIR/system/priv-app/$app/$app.apk"
        for patch in "$root/$app.apk/"*.patch; do
            LC_ALL=C patch --dry-run --batch --fuzz=0 -p1 -d "$decoded" < "$patch" || return 1
            APPLY_PATCH system "system/priv-app/$app/$app.apk" "$patch" || return 1
        done
        if [[ "$app" == "PhotoEditor_AIFull" ]]; then
            [[ ! -d "$decoded/smali_classes7" ]] || { LOGE "Photo Editor classes7 slot is already used"; return 1; }
            LC_ALL=C patch --dry-run --batch --fuzz=0 -p1 -d "$decoded" < "$video_build/0006-Add-ROM-video-bridge-helper.patch" || return 1
            APPLY_PATCH system "system/priv-app/$app/$app.apk" "$video_build/0006-Add-ROM-video-bridge-helper.patch" || return 1
            mkdir -p "$decoded/lib/arm64-v8a" || return 1
            cp "$video_build/libunica_sum_compat.so" "$decoded/lib/arm64-v8a/libunica_sum_compat.so" || return 1
        fi
        if [[ "$app" == "SamsungGallery2018" ]]; then
            # Apktool 3 supplies an untyped placeholder; older versions omit it.
            python3 "$root/repair_gallery_resources.py" "$decoded" || return 1
        fi
    done
    # Proven app-local OpenCL-to-SIMGP bridge plus one missing public JNI library.
    # Keep the platform's existing libsum and libsum_jni unchanged.
    library="$root/compat/payload/system/system/lib64/libsum_mediabuffer_jni.media.samsung.so"
    [[ "$(sha256sum "$library" | cut -d ' ' -f 1)" == 38ebd40b5a1105b815d4fe7a5c379652a7f6fa5d8f3e264c706ec6979d2c85e3 ]] || { LOGE "Gen Video media-buffer payload hash mismatch"; return 1; }
    for expected in \
        "libsum.so:694c9af419a731423a9abab69726682bc4d06656c840d070807eaa8023767d27" \
        "libsum_jni.media.samsung.so:5d20bf3d68b805edc28d8f7f1511779efd7ae200c347051ffd5b3d938c685349"; do
        [[ -f "$WORK_DIR/system/system/lib64/${expected%%:*}" ]] || { LOGE "Gen Video SUM dependency missing"; return 1; }
        [[ "$(sha256sum "$WORK_DIR/system/system/lib64/${expected%%:*}" | cut -d ' ' -f 1)" == "${expected#*:}" ]] || {
            LOGE "Gen Video SUM baseline differs: ${expected%%:*}; compatibility revalidation required"
            return 1
        }
    done
    ADD_TO_WORK_DIR "$root/compat/payload" system "system/lib64/libsum_mediabuffer_jni.media.samsung.so" 0 0 644 "u:object_r:system_file:s0" || return 1
    public_list="$WORK_DIR/system/system/etc/public.libraries-media.samsung.txt"
    [[ -f "$public_list" ]] || { LOGE "Missing public Samsung media-library list"; return 1; }
    if ! grep -qxF 'libsum_mediabuffer_jni.media.samsung.so' "$public_list"; then
        printf '\nlibsum_mediabuffer_jni.media.samsung.so\n' >> "$public_list" || return 1
    fi
    for package in com.sec.android.gallery3d com.sec.android.mimage.photoretouching; do
        ADD_TO_WORK_DIR "$root/payload" system "system/etc/permissions/privapp-permissions-$package.xml" 0 0 644 "u:object_r:system_file:s0" || return 1
    done
}
_REZOSS_INTEGRATE_GEN_VIDEO || return 1
unset -f _REZOSS_INTEGRATE_GEN_VIDEO
