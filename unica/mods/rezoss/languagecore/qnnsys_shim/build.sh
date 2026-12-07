#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 ssch71
# Build the libQnnSystem.so shim with plain clang/lld (no NDK): link against
# empty stub libc/libdl/liblog so the result only records DT_NEEDED entries.
# usage: build.sh QAIRT_INCLUDE_DIR OUT_SO
set -euo pipefail
INC=$1 OUT=$2
HERE=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
T=$(mktemp -d); trap 'rm -rf "$T"' EXIT
CC=${CLANG:-clang}
TGT=--target=aarch64-linux-android29
for l in c:"calloc memcpy" dl:"dlopen dlsym" log:"__android_log_print"; do
    name=${l%%:*} syms=${l#*:}
    : > "$T/$name.c"; for s in $syms; do echo "void $s(void){}" >> "$T/$name.c"; done
    $CC $TGT -w -fuse-ld=lld -nostdlib -shared -Wl,-soname,"lib$name.so" -o "$T/lib$name.so" "$T/$name.c"
done
$CC $TGT -fuse-ld=lld -O2 -fPIC -ffreestanding -fvisibility=hidden -I"$INC" -I"$INC/QNN" \
    -nostdlib -shared -Wl,-soname,libQnnSystem.so -Wl,-z,max-page-size=16384 -Wl,--hash-style=both \
    -L"$T" -o "$OUT" "$HERE/qnnsys_shim.c" -lc -ldl -llog
