# Copyright (c) 2026 ssch71
# SPDX-License-Identifier: GPL-3.0-or-later

# Common extra debloat list for z3q, dm1q and b5q
# Sourced from target/{z3q,dm1q,b5q}/debloat.sh
# - Missing entries are skipped silently (DELETE_FROM_WORK_DIR returns 0 on "File not found")

# I don't need
SYSTEM_DEBLOAT+="
system/app/BookmarkProvider
system/app/Fast
system/app/KidsHome_Installer
system/app/Rampart
system/app/SmartManager_v6_DeviceSecurity
system/priv-app/AREmoji
system/priv-app/HybridRadio
system/priv-app/QRreader
system/priv-app/SPPPushClient
system/priv-app/SamsungMagnifier3
system/priv-app/SwiftkeyIme
system/priv-app/SwiftkeySetting
"

# Misc
SYSTEM_DEBLOAT+="
system/app/LGUplusTsmProxy
system/app/PhotoTable
system/app/StickerCenter
"

# Gear VR (discontinued)
SYSTEM_DEBLOAT+="
system/app/HMT
"

# Unsupported on all three: no S Pen / factory test apps (absent on b5q stock)
SYSTEM_DEBLOAT+="
system/app/FactoryAirCommandManager
system/app/FactoryCameraFB
system/app/WlanTest
"
