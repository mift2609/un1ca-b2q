#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 ssch71
#
# Prepare the parts of the Qualcomm AI Runtime SDK the Language Core V73
# conversion needs (x86 converter/quantizer/context generator, Android V73
# runtime libraries) plus a Python 3.12 venv. Prints an env file to source.
#
# usage: setup_qairt.sh CACHE_DIR
set -euo pipefail
CACHE=${1:?Usage: setup_qairt.sh CACHE_DIR}
QAIRT_VERSION=${QAIRT_VERSION:-2.52.1.261105}
QAIRT_URL=${QAIRT_URL:-https://softwarecenter.qualcomm.com/api/download/software/sdks/Qualcomm_AI_Runtime_Community/All/$QAIRT_VERSION/v$QAIRT_VERSION.zip}
SDK=$CACHE/qairt-$QAIRT_VERSION
VENV=$CACHE/venv-qairt
mkdir -p "$CACHE"

if [[ ! -x "$SDK/bin/x86_64-linux-clang/qnn-context-binary-generator" || ! -f "$SDK/include/QNN/System/QnnSystemInterface.h" ]]; then
    ZIP=${QAIRT_SDK_ZIP:-$CACHE/v$QAIRT_VERSION.zip}
    if [[ ! -f "$ZIP" ]]; then
        echo "- Downloading QAIRT $QAIRT_VERSION" >&2
        curl -fL --retry 3 -o "$ZIP.part" "$QAIRT_URL"
        mv "$ZIP.part" "$ZIP"
    fi
    rm -rf "$SDK.tmp"; mkdir -p "$SDK.tmp"
    P="qairt/$QAIRT_VERSION"
    unzip -q "$ZIP" "$P/bin/x86_64-linux-clang/*" "$P/lib/x86_64-linux-clang/*" "$P/lib/python/*" \
        "$P/lib/hexagon-v73/*" "$P/lib/aarch64-android/libQnnHtp.so" "$P/lib/aarch64-android/libQnnHtpV73Stub.so" \
        "$P/lib/aarch64-android/libQnnSystem.so" "$P/include/QNN/*" -d "$SDK.tmp"
    rm -rf "$SDK"; mv "$SDK.tmp/$P" "$SDK"; rm -rf "$SDK.tmp"
    [[ -n "${QAIRT_SDK_ZIP:-}" ]] || rm -f "$ZIP"
fi

# The x86 QAIRT tools are built against LLVM libc++.
LIBCXX_DIR=
if ! ldconfig -p 2>/dev/null | grep -q 'libc++\.so\.1 '; then
    for D in /usr/lib/llvm-*/lib; do [[ -e "$D/libc++.so.1" ]] && LIBCXX_DIR=$D; done
    if [[ -z "$LIBCXX_DIR" ]]; then
        echo "- Installing libc++ for QAIRT" >&2
        sudo apt-get install -yq libc++1 libc++abi1 >&2 || { echo "libc++.so.1 missing; install libc++1" >&2; exit 1; }
    fi
fi

if [[ ! -x "$VENV/bin/python3" ]]; then
    echo "- Creating QAIRT Python venv" >&2
    DEPS=("numpy==1.26.4" "onnx==1.17.0" onnxruntime protobuf pyyaml packaging pandas scipy setuptools safetensors tokenizers)
    # QAIRT ships Python 3.10/3.12 bindings only.
    if command -v python3.12 >/dev/null && python3.12 -m venv "$VENV" 2>/dev/null; then
        "$VENV/bin/python3" -m pip install -q --upgrade pip
        "$VENV/bin/python3" -m pip install -q "${DEPS[@]}"
    else
        rm -rf "$VENV"
        python3 -m pip install -q --user uv 2>/dev/null || python3 -m pip install -q --user --break-system-packages uv
        UV=$(python3 -c 'import sysconfig,os;print(os.path.join(sysconfig.get_path("scripts","posix_user"),"uv"))')
        "$UV" venv -q -p 3.12 "$VENV"
        "$UV" pip install -q -p "$VENV/bin/python3" "${DEPS[@]}"
    fi
fi

cat <<EOF
export QAIRT_SDK_ROOT="$SDK" QNN_SDK_ROOT="$SDK"
export PYTHONPATH="$SDK/lib/python\${PYTHONPATH:+:\$PYTHONPATH}"
export LD_LIBRARY_PATH="$SDK/lib/x86_64-linux-clang${LIBCXX_DIR:+:$LIBCXX_DIR}\${LD_LIBRARY_PATH:+:\$LD_LIBRARY_PATH}"
export PATH="$VENV/bin:$SDK/bin/x86_64-linux-clang:\$PATH"
EOF
