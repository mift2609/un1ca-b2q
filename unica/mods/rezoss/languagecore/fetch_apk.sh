#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 ssch71
#
# Join the stock Samsung Language Core 2.0.00.4 APK kept in prebuilt/ as
# 95 MB parts (GitHub rejects files over 100 MB) and verify it.
# LANGUAGECORE_APK=/path/to/OfflineLanguageModel_stub.apk overrides it.
#
# usage: fetch_apk.sh OUTPUT_APK
set -euo pipefail
OUT=${1:?Usage: fetch_apk.sh OUTPUT_APK}
HERE=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
SHA=d6a83cd78e01f2d534466296dbeb76e1d089978e190f63ece3506adae3dc701c
if [[ -n "${LANGUAGECORE_APK:-}" ]]; then
    cp "$LANGUAGECORE_APK" "$OUT"
else
    shopt -s nullglob
    PARTS=("$HERE"/prebuilt/OfflineLanguageModel_stub.apk.[0-9][0-9])
    [[ ${#PARTS[@]} -gt 0 ]] || { echo "Missing $HERE/prebuilt/OfflineLanguageModel_stub.apk.NN" >&2; exit 1; }
    cat "${PARTS[@]}" > "$OUT"
fi
echo "$SHA  $OUT" | sha256sum -c - >&2
