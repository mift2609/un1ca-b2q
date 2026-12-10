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


# --- Minimal-build pass (user request: strip Knox and all unused bundled apps) ---
# Knox: apps + their permission XMLs. The Knox *framework jars* are kept -- services.jar
# and SystemUI reference them at runtime and a missing jar is a much worse failure than a
# missing app. Anything still present after this is Samsung platform glue, not Knox UI.
SYSTEM_DEBLOAT+="
system/app/KnoxAttestationAgent
system/priv-app/KnoxAttestationAgent
system/app/KnoxGuard
system/priv-app/KnoxGuard
system/app/KnoxMposAgent
system/priv-app/KnoxMposAgent
system/app/KnoxVpnServices
system/priv-app/KnoxVpnServices
system/priv-app/KnoxSetupWizardClient
system/priv-app/KnoxFolderContainer
system/priv-app/UniversalMDMClient
system/priv-app/SecurityLogAgent
system/priv-app/KnoxDesktopLauncher
system/priv-app/KnoxKeyguard
system/priv-app/DualDAR
system/priv-app/knoxddar
system/etc/knox
system/etc/secure_storage
system/preloadattest
"

# Samsung side apps: DeX suite, store fronts, cloud, pay/wallet, game services, tips
SYSTEM_DEBLOAT+="
system/app/SamsungDeX
system/priv-app/SamsungDeX
system/app/SamsungDeXHome
system/priv-app/SamsungDeXHome
system/app/SamsungDeXForPC
system/priv-app/SamsungDeXForPC
system/priv-app/DeXForPC
system/priv-app/DeXonPC
system/app/SamsungFree
system/priv-app/SamsungFree
system/app/SamsungCloud
system/priv-app/SamsungCloud
system/priv-app/SamsungCloudClient
system/app/SamsungPay
system/priv-app/SamsungPay
system/app/SamsungWallet
system/priv-app/SamsungWallet
system/priv-app/SamsungPayFrameService
system/priv-app/PaymentFramework
system/app/GameLauncher
system/priv-app/GameLauncher
system/priv-app/GameHome
system/priv-app/GameTools
system/app/GameOptimizingService
system/priv-app/GameOptimizingService
system/app/SamsungTips
system/priv-app/SamsungTips
system/app/SamsungTipsJ
system/priv-app/SamsungTipsJ
system/app/SecureFolder
system/priv-app/SecureFolder
system/app/SecureFolderSetup
system/priv-app/SecureFolderSetup
system/app/SmartSwitchAgent
system/priv-app/SmartSwitchAgent
system/app/SmartSwitch
system/priv-app/SmartSwitch
system/app/SamsungPassAutofill
system/priv-app/SamsungPassAutofill
system/app/SamsungOne
system/priv-app/SamsungOne
system/app/SamsungScan
system/priv-app/SamsungScan
system/app/SPPPushClient
system/priv-app/SPPPushClient
system/app/DiagMonAgent
system/priv-app/DiagMonAgent
system/app/SOAgent
system/priv-app/SOAgent
system/app/DeviceQualityAgent
system/priv-app/DeviceQualityAgent
system/app/CommonService
system/priv-app/CommonService
system/app/AndroidAutoStub
system/priv-app/AndroidAutoStub
system/app/GoogleFeedback
system/priv-app/GoogleFeedback
system/app/MobileFeliCaClient
system/app/MobileFeliCaMenuMainApp
system/priv-app/MobileFeliCaClient
system/priv-app/MobileFeliCaMenuMainApp
system/priv-app/NS_FeliCa
system/etc/permissions/com.felica*.xml
"

# Same apps where the donor ships them under /product
PRODUCT_DEBLOAT+="
app/SamsungFree
app/SamsungCloud
app/SamsungDeX
app/GameLauncher
app/SamsungTips
app/SamsungTipsJ
app/SPPPushClient
app/DiagMonAgent
app/SOAgent
app/DeviceQualityAgent
app/CommonService
priv-app/KnoxGuard
priv-app/KnoxAttestationAgent
priv-app/SamsungDeXHome
priv-app/SecureFolder
priv-app/SamsungCloud
priv-app/GameLauncher
priv-app/SamsungTips
priv-app/SamsungTipsJ
priv-app/SPPPushClient
priv-app/DiagMonAgent
priv-app/SOAgent
priv-app/DeviceQualityAgent
priv-app/CommonService
"


# --- Heavyweight pass, ordered by the real payload dump from run 48603965057 ---
# The first trim list was guesswork; this one is the top of the actual work_dir
# (total 12587 MB, system 9230 MB). Keep the phone usable: launcher, camera,
# gallery, keyboard, Settings, SystemUI, SamsungMessages, TTS, magnifier,
# Phonesky (Play) and SBrowser stay. Libs are never touched -- a missing .so
# that the gallery/camera dlopens is a crash, not a missing feature.
SYSTEM_DEBLOAT+="
system/priv-app/MediaSearch
system/priv-app/SamsungCloudClient
system/app/OCRDataProvider
system/app/BixbyWakeup
system/priv-app/Routines
"
PRODUCT_DEBLOAT+="
priv-app/Velvet
app/Velvet
priv-app/MediaSearch
"

# NEVER delete a file that unica/mods/* patches or checks: APPLY_PATCH/DECODE and
# `[[ -f ... ]] || ABORT` are hard failures on a missing file. Kept for that reason:
#   system/priv-app/KnoxCore          (deknox: nuke DualDAR patch)
#   system/priv-app/SamsungSmartSuggestions, system/priv-app/SemanticSearchCore
#                                     (rezoss Now Nudge/Now Brief, paradigm S26U QNN)
#   system/app/PrivateLM              (privatelm mod aborts without it)
# run 48622573888 died on exactly this: DECODE KnoxCore.apk -> File not found.
