#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Sourced by rezoss/customize.sh; use the project's copy/metadata helpers.
REZOSS_INSTALL_HORIZON_LOCK()
{
    [[ "$TARGET_CODENAME" =~ ^(dm1q|dm2q|dm3q|b5q|q5q)$ ]] || return 0
    local hl_root="$MODPATH/horizontal-lock"
    if [[ -f "$hl_root/disable" ]]; then
        LOG "- Horizontal Lock ROM experiment disabled"
        return 0
    fi
    local hl_payload="$hl_root/rom/payload"
    local hl_node="lib64/camera/components/com.qti.node.eisv3.so"
    local hl_algo="26dce4357773abe512592f4400e45e35d863ac53c1d78708c873ade1d4792abc"
    local hl_actual hl_build hl_node_payload
    [[ -f "$WORK_DIR/vendor/$hl_node" ]] || { LOGW "Horizontal Lock: EIS node missing, skipping"; return 0; }
    hl_actual="$(sha256sum "$WORK_DIR/vendor/$hl_node" | cut -d ' ' -f 1)"
    # Stock node hash, then the patched result (for re-runs on the same work dir).
    case "$hl_actual" in
        7e4f72bc10082e074424fe6f5a9d411b1740d2b9b3a9df3cec8ae4f1d4ec26a7|\
        350cdfbbec2cb092d665ff42c3071fe6e29e5fe853ce14a1b184eb9e2a908689|\
        67cf4235ab0da4b4972435b07bdd6aaec943107bc76d88693b0bf3ddca13c04a)
            hl_build="S918BXXUAZZI8"
            hl_node_payload="lib64/camera/components/com.qti.node.eisv3_rezoss_custom.so"
            ;;
        b931c265ab9c51c41bef444080e1611ea7f64aa4fd7aee3e3f9451aef81d52de|\
        fcce1baf3fbc44d9a39bee90077b4e4e47c6db5a039e6c75dfddea599fcb64c9)
            # Generated with tools/port_node.py from the S918B transplant
            hl_build="S911NKSS8GZK3"
            hl_node_payload="lib64/camera/components/com.qti.node.eisv3_rezoss_custom_S911NKSS8GZK3.so"
            ;;
        *)
            LOGW "Horizontal Lock: unsupported EIS node ($hl_actual), skipping"
            return 0
            ;;
    esac
    hl_actual="$(sha256sum "$WORK_DIR/vendor/lib64/camera/components/com.qti.eisv3.so" | cut -d ' ' -f 1)"
    [[ "$hl_actual" == "$hl_algo" ]] || { LOGW "Horizontal Lock: unsupported EIS algorithm, skipping"; return 0; }
    (cd "$hl_payload" && sha256sum --check --status SHA256SUMS) || {
        ABORT "Horizontal Lock: payload checksum failure"; return 1;
    }
    LOG "- Installing experimental mode-2 horizon adapter for $hl_build EIS node (180-degree target, fixed crop configured)"
    local hl_file hl_mode
    local -a hl_files=(
        "etc/camera/unica_horizon_lock.conf"
        "lib64/librezoss_horizon_adapter_rezoss_custom.so"
        "lib64/librezoss_horizon_adapter.so"
        "$hl_node_payload"
    )
    # The bundled stock-node backup is the S918B one; only ship it on that build.
    if [[ "$hl_build" == "S918BXXUAZZI8" ]]; then
        hl_files=("etc/camera/unica_horizon_lock" "${hl_files[@]}")
    fi
    for hl_file in "${hl_files[@]}"; do
        hl_mode=644
        [[ -d "$hl_payload/vendor/$hl_file" ]] && hl_mode=755
        if [[ "$hl_file" == "$hl_node_payload" ]]; then
            # CamX requires its stock component basename. Install one regular
            # file, not two discoverable components or a runtime path alias.
            (
                hl_stage="$(mktemp -d "${TMP_DIR:-/tmp}/rezoss-hl-name.XXXXXX")" || exit 1
                trap 'rm -f -- "$hl_stage/vendor/$hl_node"; rmdir -- "$hl_stage/vendor/lib64/camera/components" "$hl_stage/vendor/lib64/camera" "$hl_stage/vendor/lib64" "$hl_stage/vendor" "$hl_stage" 2>/dev/null || true' EXIT
                mkdir -p "$hl_stage/vendor/lib64/camera/components" || exit 1
                cp -a "$hl_payload/vendor/$hl_node_payload" "$hl_stage/vendor/$hl_node" || exit 1
                ADD_TO_WORK_DIR "$hl_stage" "vendor" "$hl_node" 0 0 644 "u:object_r:vendor_file:s0"
            ) || return 1
        else
            ADD_TO_WORK_DIR "$hl_payload" "vendor" "$hl_file" 0 0 "$hl_mode" "u:object_r:vendor_file:s0" || return 1
        fi
    done
}
REZOSS_INSTALL_HORIZON_LOCK
