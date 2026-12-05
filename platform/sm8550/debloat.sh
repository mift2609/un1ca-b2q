# Copyright (c) 2026 Salvo Giangreco

# SPDX-License-Identifier: GPL-3.0-or-later

# Debloat list for Snapdragon 8 Gen 2 devices (sm8550)
# - Add entries inside the specific partition containing that file (<PARTITION>_DEBLOAT+="")
# - DO NOT add the partition name at the start of any entry (eg. "/system/dpolicy_system")
# - DO NOT add a slash at the start of any entry (eg. "/dpolicy_system")

# system_ext cleanup
SYSTEM_EXT_DEBLOAT+="
etc/permissions/com.qti.location.sdk.xml
etc/permissions/com.qualcomm.location.xml
etc/permissions/privapp-permissions-com.qualcomm.location.xml
framework/com.qti.location.sdk.jar
priv-app/com.qualcomm.location
"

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

# No S Pen / factory test apps
SYSTEM_DEBLOAT+="
system/app/FactoryAirCommandManager
system/app/FactoryCameraFB
system/app/WlanTest
system/priv-app/FactoryTestProvider
"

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

# No S Pen / factory test apps
SYSTEM_DEBLOAT+="
system/app/FactoryAirCommandManager
system/app/FactoryCameraFB
system/app/WlanTest
system/priv-app/FactoryTestProvider
"
