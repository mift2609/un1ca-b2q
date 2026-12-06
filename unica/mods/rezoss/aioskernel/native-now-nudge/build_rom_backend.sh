#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Build the ROM AIOS backend: the V73 base runner plus the Rezoss text backend.
# Local generation uses the separately installed Qwen3 V73 model APK; API
# providers stay optional. Samsung apps use the on-device Language Core.
set -euo pipefail
: "${SRC_DIR:?Source buildenv.sh <target> first}"
OUTPUT=${1:?Usage: build_rom_backend.sh NEW_OUTPUT_APK}
[[ ! -e "$OUTPUT" ]] || { echo "Refusing existing output: $OUTPUT" >&2; exit 1; }
ROOT=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
SDK=${ANDROID_HOME:-$HOME/Android/Sdk}; TOOLS=$SDK/build-tools/37.0.0
WORK=$(mktemp -d /tmp/unica-aios-backend.XXXXXX)
[[ "${UNICA_KEEP_TMP:-false}" == true ]] || trap 'rm -rf -- "$WORK"' EXIT
BASE=$ROOT/prebuilt/AIOS-V73-base.apk
printf '%s  %s\n' aef3822a21d4c8821bbfd0b8db2630d8db7b3a1f86bd3d3e9c5e2a0f7fbd5a8c "$BASE" | sha256sum -c -
STAGE=$WORK/stage
mkdir -p "$STAGE/classes" "$STAGE/dex"
cp -a "$ROOT/backend" "$STAGE/"
python3 - "$STAGE/backend/AndroidManifest.xml" <<'PY'
import sys,xml.etree.ElementTree as ET
path=sys.argv[1];ns='{http://schemas.android.com/apk/res/android}'
ET.register_namespace('android',ns[1:-1]);tree=ET.parse(path);root=tree.getroot()
root.set(ns+'versionCode','142801300');root.set(ns+'versionName','1.4.30')
root.find('application').set(ns+'label','AIOS')
tree.write(path,encoding='utf-8',xml_declaration=True)
PY
mapfile -t SOURCES < <(find "$STAGE/backend/java" -name '*.java' -type f | sort)
javac -source 8 -target 8 -Xlint:-options -classpath "$SDK/platforms/android-37.0/android.jar" -d "$STAGE/classes" "${SOURCES[@]}"
jar cf "$STAGE/backend.jar" -C "$STAGE/classes" .
"$TOOLS/d8" --min-api 30 --lib "$SDK/platforms/android-37.0/android.jar" --output "$STAGE/dex" "$STAGE/backend.jar"
"$TOOLS/aapt2" link --manifest "$STAGE/backend/AndroidManifest.xml" -I "$SDK/platforms/android-37.0/android.jar" -o "$STAGE/manifest.apk"
python3 "$ROOT/backend/package.py" "$BASE" "$STAGE"
"$TOOLS/zipalign" -P 16 -f 4 "$STAGE/unsigned.apk" "$STAGE/aligned.apk"
CERT=aosp
if ${ROM_IS_OFFICIAL:-false}; then CERT=unica; fi
mkdir -p "$(dirname -- "$OUTPUT")"
"$TOOLS/apksigner" sign --key "$SRC_DIR/security/${CERT}_platform.pk8" --cert "$SRC_DIR/security/${CERT}_platform.x509.pem" --out "$OUTPUT" "$STAGE/aligned.apk"
"$TOOLS/apksigner" verify "$OUTPUT"
"$TOOLS/zipalign" -c -P 16 4 "$OUTPUT"
unzip -tq "$OUTPUT"
unzip -l "$OUTPUT" | grep -q 'lib/arm64-v8a/libnudge_runner.so' || { echo "V73 runner missing from AIOS backend" >&2; exit 1; }
printf 'Built AIOS backend: %s\n' "$OUTPUT"
