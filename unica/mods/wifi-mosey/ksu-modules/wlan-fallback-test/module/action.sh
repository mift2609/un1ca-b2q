#!/system/bin/sh
# Copyright (c) 2026 Rezoss
# SPDX-License-Identifier: GPL-3.0-or-later
STATE=/data/adb/wlanfb-test
echo "== boot.log"; tail -n 20 "$STATE/boot.log" 2>/dev/null
echo; echo "== live driver: $(getprop vendor.wlan.driver.version)"
cmd wifi status 2>&1 | head -4
echo; echo "== result.txt"; head -n 12 "$STATE/result.txt" 2>/dev/null
