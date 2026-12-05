# Copyright (c) 2026 ssch71
# SPDX-License-Identifier: GPL-3.0-or-later

# Debloat list for Galaxy S20 Ultra (Snapdragon) (z3q)
# - Add entries inside the specific partition containing that file (<PARTITION>_DEBLOAT+="")
# - DO NOT add the partition name at the start of any entry (eg. "/system/dpolicy_system")
# - DO NOT add a slash at the start of any entry (eg. "/dpolicy_system")
# - Keep LedBackCoverAppHubble: z3q supports LED back cover

# Common z3q/dm1q/b5q list
source "$SRC_DIR/unica/debloat-phones.sh"
