#!/system/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later
[ "$BOOTMODE" = true ] || abort "Install from Magisk in booted Android."
[ "$ARCH" = arm64 ] || abort "Requires arm64."
[ "${API:-0}" -ge 35 ] || abort "Requires Android API 35 or newer."
[ "$(getprop ro.soc.model)" = SM8550 ] || abort "This test module is pinned to the SM8550 Galaxy S23 Ultra."
[ -s "$MODPATH/system/app/ExperimentalLiveEffect/ExperimentalLiveEffect.apk" ] || abort "Test APK is missing."
[ -s "$MODPATH/payload.sha256" ] || abort "Payload checksum is missing."
(cd "$MODPATH" && sha256sum -c payload.sha256) || abort "Payload verification failed."
ui_print "- Adds a separate, non-privileged experimental wallpaper app."
ui_print "- It activates only when selected from the wallpaper picker."
ui_print "- Samsung wallpaper type 408 and Dressroom patches are not modified."
ui_print "- Disable/remove this module and reboot to restore the previous app state."
set_perm_recursive "$MODPATH/system" 0 0 0755 0644
