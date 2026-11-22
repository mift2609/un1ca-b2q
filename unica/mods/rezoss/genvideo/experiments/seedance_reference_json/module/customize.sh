#!/system/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later
[ "$ARCH" = arm64 ] || abort "ARM64 required"
[ "$(getprop ro.product.device)" = dm3q ] || abort "This trial is only for dm3q"
[ "$(sha256sum /system/lib64/libsum_jni.media.samsung.so | cut -d ' ' -f 1)" = 5d20bf3d68b805edc28d8f7f1511779efd7ae200c347051ffd5b3d938c685349 ] || abort "Shared SUM JNI differs; disable the old shared-library trial first"
[ "$(sha256sum /system/lib64/libsum.so | cut -d ' ' -f 1)" = 694c9af419a731423a9abab69726682bc4d06656c840d070807eaa8023767d27 ] || abort "libsum baseline differs"
actual_apk=$(sha256sum /system/priv-app/PhotoEditor_AIFull/PhotoEditor_AIFull.apk | cut -d ' ' -f 1)
case "$actual_apk" in
    e9492f2ea534acc9089f15d4fdbcf9e6b5c10c968b96c3690ed67ab7697130e2|54e95390a2d3ac372c0c74e8a7d87b932393be1008221a48260005ce5601c3df|01264ec8dfc2d8f1c758c7018c95b40e283d735896736be57c9505195d9817fd|ebcc6ce42596ce594881c5fdf0ea899e11de9b8c2e044a30afd14972d8660161|f714b49ec79f65ba831662e64003fe5d2151c8c467767bd722928e127b9b9cac|ba5a37a88ba733ea73af1027b56c702105a1620c9baaa3884ee439ec3e5c8bb6|5f183558aeee1f6c07c7318dc910b2fcf452b88c9d5641672b3ed7d4419aec53|e090688f4d2aa4b1435c33f78f805089ae19d50be0c6a3a99e370769f11d2402|e4d1478a32d2b953cfb0b4f62607e07407758dd51e622e22da8a588bfe4e23d0) ;;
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
ui_print "SEEDANCE 2.5 TRIAL: direct requests to ai.sinarcloud.com."
ui_print "Selected photos and translated/custom prompt go to your API provider."
ui_print "API generation can consume your balance. No automatic generation retries."
ui_print "REFERENCE JSON: dashboard fields on public API. Acceptance unverified."
token_source=/sdcard/Download/unica-seedance-api-key.txt
[ -f "$token_source" ] || token_source=/sdcard/Donwload/unica-seedance-api-key.txt
private=/data/user/0/com.sec.android.mimage.photoretouching/files
if [ -f "$token_source" ]; then
    [ -d "$private" ] || abort "Open Photo Editor once before importing the API key"
    [ "$(wc -c < "$token_source")" -le 4096 ] || abort "API key file is too large"
    token=$(cat "$token_source")
    token=$(printf '%s' "$token" | tr -d '\r')
    # Android toybox grep rejects repetition counts above RE_DUP_MAX.
    # Use shell length and character checks; never print the credential.
    LC_ALL=C
    export LC_ALL
    utf8_bom=$(printf '\357\273\277')
    case "$token" in "$utf8_bom"*) token=${token#"$utf8_bom"};; esac
    unset utf8_bom
    [ "${#token}" -ge 8 ] && [ "${#token}" -le 4096 ] || abort "Invalid API key length"
    case "$token" in
        *[![:graph:]]*) abort "Invalid API key file: use one line of ASCII text without spaces";;
    esac
    owner=$(stat -c '%u:%g' "$private") || abort "Cannot determine Photo Editor ownership"
    umask 077
    printf '%s' "$token" > "$private/unica_seedance_api_key.new" || abort "Cannot write private API key"
    unset token
    chown "$owner" "$private/unica_seedance_api_key.new" || abort "Cannot set API key owner"
    chmod 600 "$private/unica_seedance_api_key.new" || abort "Cannot set API key permissions"
    mv "$private/unica_seedance_api_key.new" "$private/unica_seedance_api_key" || abort "Cannot import private API key"
    restorecon "$private/unica_seedance_api_key" || abort "Cannot restore private API key context"
    ui_print "API key imported into private storage (mode 600)."
    ui_print "Delete the Download key file after installation. Never share it."
elif [ -f "$private/unica_seedance_api_key" ]; then
    ui_print "Keeping the existing private SinarCloud API key."
else
    ui_print "No API key supplied. Generation will fail until you add it and reinstall."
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
ui_print "To roll back: disable this module, reboot, then install your prior trial."
