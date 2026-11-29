# shellcheck shell=bash
# shellcheck disable=SC2034
SKIPUNZIP=1

[ "$SOURCE_PLATFORM_SDK_VERSION" -ge 37 ] || return 0

# The S20 vendor lacks the donor's AIDL Engineering Mode service. Querying
# EM token 64 blocks the credential confirmation UI for five seconds.
SMALI_PATCH "system" "system/priv-app/SecSettings/SecSettings.apk" \
    "smali_classes3/com/samsung/android/settings/lockscreen/LockUtils.smali" \
    "return" "isEmTokenAllowed(Lcom/android/settings/SettingsActivity;)Z" "false" || return 1
