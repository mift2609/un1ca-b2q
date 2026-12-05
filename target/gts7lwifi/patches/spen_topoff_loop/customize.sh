# shellcheck disable=SC2034
SKIPUNZIP=1

# S Pen attached at 100 percent, tablet on battery: AirCommand re-arms "additional charge" about once
# a minute, forever.
#
# WHAT IT COSTS. Measured on 1.1.4 (ops/proposals/spen_charging_wakelock_20260930.md, 57 minutes on
# battery, screen off, pen attached and full): "Starting additional charge for 100% battery level"
# 100 times an hour, wakelock AirCmd:SpenCharging 292 s an hour (the top app wakelock), AirCommand
# CPU 62 s an hour, and every pen report fans out as a broadcast that wakes Settings Intelligence in
# two users and redraws the battery widget. The Wacom charging the pen for the minute itself is on
# top of that and is not in batterystats.
#
# WHY. When the pen's 1-minute START charge ends it reports DISCHARGING and Battery:100 over BLE.
# The BLE driver calls every listener with (new level, old level) without comparing them, and the
# charge controller (BleSpenGenericChargeController, obfuscated - K2/i.a on 7.2.30.2) re-arms on every report:
# a 60 s wakelock, then one second later, at 100 percent with no charger, STOP(5) + START(3) - the
# pen charges for another minute, reports 100 again, and round it goes. 97.6 percent of the reports
# in the capture were 100 -> 100.
#
# Stock T970 (AirCommand 7.2.30.2) has the same class, branch and command values, so this is an
# improvement on stock, not a port fix. No floating feature changes it: the donor knows only the
# "sticky" and "builtin" pen types, anything else drops to NONBLE and loses every BLE pen feature.
#
# WHAT THIS CHANGES. Three instructions at the top of the listener: an unchanged report of 100
# returns. A level that moves (100 -> 90, 90 -> 100), attaching the pen, a BLE reconnect, plugging
# or unplugging the charger, the temperature cut-off lifting, and DISCHARGING below 100 still re-arm
# exactly as before - those come through other paths or with a changed level.
#
# The anchor is the listener's own log string, not .locals, a label or the obfuscated class name: apktool decodes the method
# with .locals 2 (baksmali says .registers 6), and its labels are renumbered on every decode.

LOG_STEP_IN "- S Pen 100% top-off loop"

_APK="system/priv-app/AirCommand/AirCommand.apk"
_DIR="$APKTOOL_DIR/system/priv-app/AirCommand/AirCommand.apk"

DECODE_APK "system" "$_APK" || ABORT "! Failed to decode $_APK"

# The obfuscated names (K2/i, Y2/g, ...) move with every AirCommand update, so find the listener by
# its strings: the class that logs "onBatteryLevelChanged : " and names itself
# "BleSpenGenericChargeController".
_EP=""
while IFS= read -r _F; do
    grep -qF '"BleSpenGenericChargeController"' "$_F" || continue
    [ -z "$_EP" ] || ABORT "! More than one S Pen charge-controller candidate:
      ${_EP#"$_DIR"/}
      ${_F#"$_DIR"/}"
    _EP="$_F"
done < <(grep -rlF --include='*.smali' '"onBatteryLevelChanged : "' "$_DIR")
[ -n "$_EP" ] || ABORT "! S Pen charge-controller listener not found in $_APK"
_SMALI="${_EP#"$_DIR"/}"

# The listener is the (L...;II)V method holding the anchor. Take its signature and the anchor line
# (register included) from the decoded file instead of hardcoding them.
_METHOD_LINE="$(awk '/^\.method/ { m = $0 } /const-string v[0-9]+, "onBatteryLevelChanged : "/ { print m; exit }' "$_EP")"
_METHOD="${_METHOD_LINE##* }"
[[ "$_METHOD" =~ \;II\)V$ ]] || ABORT "! Unexpected listener signature in $_SMALI: \"$_METHOD_LINE\""
_ANCHOR="$(grep -m1 -E '^\s*const-string v[0-9]+, "onBatteryLevelChanged : "' "$_EP" | sed 's/^[[:space:]]*//')"
_REG="$(sed -E 's/^const-string (v[0-9]+),.*/\1/' <<< "$_ANCHOR")"

# (new level, old level) are p2/p3 on an instance method, p1/p2 on a static one.
if [[ "$_METHOD_LINE" == *" static "* ]]; then
    _NEW="p1"; _OLD="p2"
else
    _NEW="p2"; _OLD="p3"
fi

LOG "- Listener: $_SMALI -> $_METHOD"

SMALI_PATCH "system" "$_APK" "$_SMALI" "replace" \
    "$_METHOD" \
    "$_ANCHOR" \
    "    if-ne $_NEW, $_OLD, :minsos_level_changed\n\n    const/16 $_REG, 0x64\n\n    if-ne $_NEW, $_REG, :minsos_level_changed\n\n    return-void\n\n    :minsos_level_changed\n    $_ANCHOR" \
    || ABORT "! SMALI_PATCH failed on $_SMALI"

# SMALI_PATCH returns 0 on a missing line, so assert on the file instead of trusting the call.
[ "$(grep -c ':minsos_level_changed' "$_EP")" = "3" ] \
    || ABORT "! 100 -> 100 guard not applied - the S Pen top-off loop would ship"

LOG "- S Pen charge controller no longer re-arms on an unchanged 100% report"
unset _APK _DIR _F _EP _SMALI _METHOD_LINE _METHOD _ANCHOR _REG _NEW _OLD
LOG_STEP_OUT
