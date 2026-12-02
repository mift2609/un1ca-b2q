#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Rebuild payload/system/lib64/libArtifactDetector_v1.camera.samsung.so from artifact_stub.c.
# Update the hash in integrate.sh afterwards. Maintainer tool; not run by the ROM build.
set -euo pipefail
ROOT=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
SDK=${ANDROID_HOME:-$HOME/Android/Sdk}
NDK=${ANDROID_NDK_HOME:-$SDK/ndk/30.0.16248370}
"$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android30-clang" -shared -fPIC -O2 -Wall \
    -Wno-unused-parameter -Wl,-soname,libArtifactDetector_v1.camera.samsung.so \
    -o "$ROOT/../payload/system/lib64/libArtifactDetector_v1.camera.samsung.so" "$ROOT/artifact_stub.c" -llog
sha256sum "$ROOT/../payload/system/lib64/libArtifactDetector_v1.camera.samsung.so"
