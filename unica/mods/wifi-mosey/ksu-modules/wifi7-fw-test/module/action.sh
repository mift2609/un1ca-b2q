#!/system/bin/sh
# Copyright (c) 2026 Rezoss
# SPDX-License-Identifier: GPL-3.0-or-later
STATE=/data/adb/wifi7fw-test
echo "== boot.log"; tail -n 20 "$STATE/boot.log" 2>/dev/null
echo; echo "== live"
grep " /vendor/firmware/kiwi/" /proc/self/mountinfo | awk '{print $5}'
cmd wifi get-device-wiphy-capabilities wlan0 2>&1
echo; echo "== result.txt (summary)"
grep -E "ok=|fw_build_id|Target does not support 11BE|80211beSupported" "$STATE/result.txt" 2>/dev/null | cut -c1-200
