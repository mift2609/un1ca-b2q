#!/system/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later
[ "$ARCH" = arm64 ] || abort "ARM64 required"
[ "$(getprop ro.product.device)" = dm3q ] || abort "This trial is only for dm3q"
[ "$(sha256sum /system/lib64/libsum_jni.media.samsung.so | cut -d ' ' -f 1)" = 5d20bf3d68b805edc28d8f7f1511779efd7ae200c347051ffd5b3d938c685349 ] || abort "Shared SUM JNI differs; disable the old shared-library trial first"
[ "$(sha256sum /system/lib64/libsum.so | cut -d ' ' -f 1)" = 694c9af419a731423a9abab69726682bc4d06656c840d070807eaa8023767d27 ] || abort "libsum baseline differs"
actual_apk=$(sha256sum /system/priv-app/PhotoEditor_AIFull/PhotoEditor_AIFull.apk | cut -d ' ' -f 1)
case "$actual_apk" in
    e9492f2ea534acc9089f15d4fdbcf9e6b5c10c968b96c3690ed67ab7697130e2|54e95390a2d3ac372c0c74e8a7d87b932393be1008221a48260005ce5601c3df|01264ec8dfc2d8f1c758c7018c95b40e283d735896736be57c9505195d9817fd|ebcc6ce42596ce594881c5fdf0ea899e11de9b8c2e044a30afd14972d8660161|f714b49ec79f65ba831662e64003fe5d2151c8c467767bd722928e127b9b9cac) ;;
    *) abort "Photo Editor baseline differs; revalidation required";;
esac
active=$(pm path com.sec.android.mimage.photoretouching)
case "$active" in *'/data/app/'*) abort "A Photo Editor update overrides the system APK";; esac
public_hash=$(sha256sum /system/etc/public.libraries-media.samsung.txt | cut -d ' ' -f 1)
case "$public_hash" in
    0f8bf4ed11b5077e5bd2f44d1f894cbb284066444525efecfd4af7166118988a|697a322c791eb6e879123bc46f5cbd7f713c9f08f552fc3594255090823f7e46) ;;
    *) abort "Public-library list changed; revalidate merge";;
esac
if [ -f /system/lib64/libsum_mediabuffer_jni.media.samsung.so ]; then
    [ "$(sha256sum /system/lib64/libsum_mediabuffer_jni.media.samsung.so | cut -d ' ' -f 1)" = 38ebd40b5a1105b815d4fe7a5c379652a7f6fa5d8f3e264c706ec6979d2c85e3 ] || abort "Media-buffer library differs"
fi
ui_print "SAMSUNG FIRST: Original Samsung request runs first."
ui_print "On failure, one Wan fallback uploads your photo to a community Hugging Face Space."
ui_print "One photo, 3-5 seconds, approximately 480p. Presets use approximate prompts."
ui_print "No Samsung credentials or account tokens are sent to the Space."
ui_print "Free quota and service availability are not guaranteed."
token_source=/sdcard/Download/unica-wan-hf-token.txt
private=/data/user/0/com.sec.android.mimage.photoretouching/files
if [ -f "$token_source" ]; then
    [ -d "$private" ] || abort "Open Photo Editor once before importing the token"
    [ "$(wc -c < "$token_source")" -le 512 ] || abort "Token file is too large"
    token=$(tr -d '\r\n' < "$token_source")
    printf '%s' "$token" | grep -Eq '^hf_[A-Za-z0-9]{10,200}$' || abort "Invalid token file format"
    owner=$(stat -c '%u:%g' "$private") || abort "Cannot determine Photo Editor ownership"
    umask 077
    printf '%s\n' "$token" > "$private/unica_wan_hf_token.new" || abort "Cannot write private token"
    unset token
    chown "$owner" "$private/unica_wan_hf_token.new" || abort "Cannot set token owner"
    chmod 600 "$private/unica_wan_hf_token.new" || abort "Cannot set token permissions"
    mv "$private/unica_wan_hf_token.new" "$private/unica_wan_hf_token" || abort "Cannot import private token"
    restorecon "$private/unica_wan_hf_token" || abort "Cannot restore private token context"
    ui_print "Token imported into Photo Editor private storage (mode 600)."
    ui_print "Delete the Download token file after installation. Never share it."
elif [ -f "$private/unica_wan_hf_token" ]; then
    ui_print "Keeping the existing private Hugging Face token."
else
    ui_print "No token supplied: anonymous free quota limits still apply."
fi
set_perm_recursive "$MODPATH/system" 0 0 0755 0644
list=/data/adb/mountify/modules.txt
if [ -f /data/adb/modules/mountify/module.prop ] && [ -f "$list" ]; then
    cp -p "$list" "$MODPATH/mountify-list.before"
    if ! grep -qx unica_genvideo_app_compat "$list"; then
        printf '\nunica_genvideo_app_compat\n' >> "$list"
    fi
    touch "$MODPATH/mountify-added"
fi
ui_print "This updates the existing AppCompat module. Reboot manually to test."
ui_print "Reinstall AppCompat v2 and reboot to restore the Samsung backend."
