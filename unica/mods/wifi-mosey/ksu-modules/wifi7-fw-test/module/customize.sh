# Copyright (c) 2026 Rezoss
# SPDX-License-Identifier: GPL-3.0-or-later
[ "$(getprop ro.product.vendor.device)" = dm3q ] || abort "! SM-S918B (dm3q) only"
[ -f /vendor/firmware/kiwi/amss20.bin ] || abort "! /vendor/firmware/kiwi/amss20.bin not found"
rm -f /data/adb/wifi7fw-test/pending
ui_print "- S26U HMT.2.0 Wi-Fi firmware test (bind mount, S23U BDF kept)"
ui_print "- Logs: /data/adb/wifi7fw-test/{boot.log,result.txt}"
ui_print "- Auto-disables if Wi-Fi fails or boot does not complete"
ui_print "- Also swap regdb.bin: touch /data/adb/wifi7fw-test/swap_regdb"
