# b2q (Galaxy Z Flip3) size trim
# SPDX-License-Identifier: GPL-3.0-or-later
#
# The donor (SM-S911N, dm1q) fits a 11 GiB super partition; b2q only has 8.5 GiB
# (TARGET_SAMSUNG_DYNAMIC_PARTITIONS_SIZE=9122611200) and the One UI 9 payload
# overflows it by ~277 MiB. Drop the largest optional apps so the dynamic
# partition op list still fits. DELETE_FROM_WORK_DIR skips missing entries
# quietly, so listing both system/ and product/ spellings is safe.

# AR Zone / AR Emoji (gimmick camera modes)
SYSTEM_DEBLOAT+="
system/app/ARZone
system/priv-app/ARZone
system/app/AREmoji
system/priv-app/AREmoji
"

# Bixby suite
SYSTEM_DEBLOAT+="
system/app/BixbyVisionFramework
system/priv-app/BixbyVisionFramework
system/app/BixbyVoice
system/priv-app/BixbyVoice
system/app/BixbyInterpreter
system/priv-app/BixbyInterpreter
system/app/Bixby
system/priv-app/Bixby
system/priv-app/SamsungBixbyService
"

# SmartThings / IoT
SYSTEM_DEBLOAT+="
system/app/SmartThings
system/priv-app/SmartThings
"

# Samsung Health / Members / Kids / PenUp / GlobalGoals
SYSTEM_DEBLOAT+="
system/app/SamsungHealth
system/priv-app/SamsungHealth
system/app/SamsungMembers
system/priv-app/SamsungMembers
system/app/KidsHome
system/priv-app/KidsHome
system/app/PenUp
system/priv-app/PenUp
system/app/SamsungGlobalGoals
system/priv-app/SamsungGlobalGoals
"

# Bixby Vision object/scene recognition backend
SYSTEM_DEBLOAT+="
system/priv-app/VisionIntelligence
system/app/VisionIntelligence
"

# Samsung Notes
SYSTEM_DEBLOAT+="
system/app/SamsungNotes
system/priv-app/SamsungNotes
"

# Same apps when the donor ships them under /product
PRODUCT_DEBLOAT+="
app/ARZone
app/AREmoji
app/SmartThings
app/SamsungHealth
app/SamsungMembers
app/KidsHome
app/PenUp
app/SamsungNotes
priv-app/VisionIntelligence
priv-app/BixbyVisionFramework
"
