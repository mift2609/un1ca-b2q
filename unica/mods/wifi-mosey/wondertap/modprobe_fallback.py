#!/usr/bin/env python3
# Copyright (c) 2026 Rezoss
# SPDX-License-Identifier: GPL-3.0-or-later
"""Teach vendor_modprobe.sh to prefer the Mosey WLAN stack with stock fallback.

qca_cld3_kiwi_v2.ko is loaded from lib/modules/mosey (Mosey/Wondertap driver,
built for one kernel) first. If it does not load, e.g. a custom kernel whose
symbol CRCs differ, the untouched stock driver in lib/modules is loaded, so
Wi-Fi keeps working and only Apple sharing is lost. Device-tested 2026-11-30
(stock 5.2.1.55D works with the ROM WLAN.HMT.2.0 firmware).
"""
import sys
from pathlib import Path

MARKER = "# UN1CA wifi-mosey: Mosey WLAN stack with stock fallback"
FUNC_ANCHOR = 'for dir in ${POSSIBLE_DIRS} ;\n'
LOOP_ANCHOR = ('\tfor module in ${other_modules}; do\n'
               '\t\t( ${MODPROBE} -b -d ${dir} -a ${module} > /dev/null ) &\n')
FUNC = MARKER + '''
# Our qca_cld3_kiwi_v2 registers as module "qca_cld3_kiwi_v2", stock as "kiwi_v2";
# never load the stock one while ours is live.
unica_load_wlan()
{
	if [ -e $1/mosey/modules.dep ] && \\
	   ${MODPROBE} -b -d $1/mosey -a qca_cld3_kiwi_v2 > /dev/null 2>&1 && \\
	   [ -d /sys/module/qca_cld3_kiwi_v2 ]; then
		${MODPROBE} -b -d $1/mosey -a wonder > /dev/null 2>&1
		return 0
	fi
	[ -d /sys/module/qca_cld3_kiwi_v2 ] || ${MODPROBE} -b -d $1 -a qca_cld3_kiwi_v2 > /dev/null
}

'''
LOOP = ('\tfor module in ${other_modules}; do\n'
        '\t\tif [ "${module}" = "qca_cld3_kiwi_v2.ko" ]; then\n'
        '\t\t\t( unica_load_wlan ${dir} ) &\n'
        '\t\t\tcontinue\n'
        '\t\tfi\n'
        '\t\t( ${MODPROBE} -b -d ${dir} -a ${module} > /dev/null ) &\n')


def main():
    if len(sys.argv) != 2:
        sys.exit("usage: modprobe_fallback.py <work_dir>/vendor/bin/vendor_modprobe.sh")
    path = Path(sys.argv[1])
    text = path.read_text()
    if MARKER in text:
        print("vendor_modprobe.sh already has the Mosey WLAN fallback")
        return
    if text.count(FUNC_ANCHOR) != 1 or text.count(LOOP_ANCHOR) != 1:
        sys.exit("vendor_modprobe.sh layout changed; refusing to patch the WLAN fallback")
    text = text.replace(FUNC_ANCHOR, FUNC + FUNC_ANCHOR).replace(LOOP_ANCHOR, LOOP)
    path.write_text(text)
    print("vendor_modprobe.sh: Mosey WLAN stack first, stock driver fallback")


if __name__ == "__main__":
    main()
