# Copyright (c) 2026 ssch71
# SPDX-License-Identifier: GPL-3.0-or-later

# Debloat list for Galaxy S20 Ultra (Snapdragon) (z3q)
# - Add entries inside the specific partition containing that file (<PARTITION>_DEBLOAT+="")
# - DO NOT add the partition name at the start of any entry (eg. "/system/dpolicy_system")
# - DO NOT add a slash at the start of any entry (eg. "/dpolicy_system")

# Common z3q/dm1q/b5q list
source "$SRC_DIR/unica/debloat-phones.sh"

# Unsupported on z3q (S23 qssi source on SM8250)
# - Adreno 740 updatable driver, useless on Adreno 650
SYSTEM_DEBLOAT+="
system/priv-app/GameDriver-SM8550
"
