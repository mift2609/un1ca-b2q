# Copyright (c) 2026 Rezoss
# SPDX-License-Identifier: GPL-3.0-or-later
[ "$(getprop ro.product.vendor.device)" = dm3q ] || abort "! SM-S918B (dm3q) only"
[ -f /vendor_dlkm/lib/modules/qca_cld3_kiwi_v2.ko ] || abort "! qca_cld3_kiwi_v2.ko not found"
rm -f /data/adb/wlanfb-test/pending
ui_print "- Stock WLAN driver 5.2.1.55D + ROM HMT.2.0 firmware test"
ui_print "- AirDrop is unavailable while this module is enabled"
ui_print "- Logs: /data/adb/wlanfb-test/{boot.log,result.txt}"
ui_print "- Auto-disables if Wi-Fi fails or boot does not complete"
