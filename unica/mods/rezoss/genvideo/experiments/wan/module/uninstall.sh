#!/system/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later
MODDIR=${0%/*}
list=/data/adb/mountify/modules.txt
if [ -f "$MODDIR/mountify-added" ] && [ -f "$list" ]; then
    sed '/^unica_genvideo_app_compat$/d' "$list" > "$list.wan-tmp" && cat "$list.wan-tmp" > "$list"
fi
