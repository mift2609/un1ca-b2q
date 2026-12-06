#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 ssch71
#
# Assemble the stock Samsung Language Core 2.0.00.4 APK from the split copy in
# the "prebuilts/languagecore" branch (GitHub rejects files over 100 MB).
# LANGUAGECORE_APK=/path/to/OfflineLanguageModel_stub.apk skips the fetch.
#
# usage: fetch_apk.sh OUTPUT_APK
set -euo pipefail
: "${SRC_DIR:?Source buildenv.sh <target> first}"
OUT=${1:?Usage: fetch_apk.sh OUTPUT_APK}
SHA=d6a83cd78e01f2d534466296dbeb76e1d089978e190f63ece3506adae3dc701c
BRANCH=${LANGUAGECORE_BRANCH:-prebuilts/languagecore}
REMOTE=${LANGUAGECORE_REMOTE:-origin}
if [[ -n "${LANGUAGECORE_APK:-}" ]]; then
    cp "$LANGUAGECORE_APK" "$OUT"
else
    REF="refs/languagecore/$BRANCH"
    git -C "$SRC_DIR" fetch --depth=1 "$REMOTE" "+refs/heads/$BRANCH:$REF" >&2
    : > "$OUT"
    for PART in $(git -C "$SRC_DIR" ls-tree --name-only "$REF" | grep '^OfflineLanguageModel_stub\.apk\.[0-9][0-9]$' | sort); do
        git -C "$SRC_DIR" cat-file blob "$REF:$PART" >> "$OUT"
    done
fi
echo "$SHA  $OUT" | sha256sum -c - >&2
