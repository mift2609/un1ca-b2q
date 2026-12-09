#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 ssch71
# ONNX -> quantized DLC for one Language Core graph, keeping the stock I/O encodings.
# usage: qnn_graph.sh GRAPH_NAME ONNX CTX_INFO CALIB_LIST OUT_DIR [WEIGHT_BITS] [MLP_BITS]
# MLP_BITS below 8 gives the MLP gate/up weights per-channel encodings of that width and
# keeps the embedding table at 8 bits (see make_io_overrides.py).
set -euo pipefail
G=$1 ONNX=$2 INFO=$3 CAL=$4 OUT=$5 WB=${6:-8} MB=${7:-8}
HERE=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
mkdir -p "$OUT/f"
python3 "$HERE/make_io_overrides.py" "$INFO" "$G" "$OUT/$G.io.json" "$ONNX" "$MB"
qairt-converter --input_network "$ONNX" --quantization_overrides "$OUT/$G.io.json" \
    --output_path "$OUT/f/$G.dlc" --remove_unused_inputs > "$OUT/$G.convert.log" 2>&1
# The DLC graph name follows the file name, so the quantized DLC must be named after the graph.
mkdir -p "$OUT/q"
qairt-quantizer --input_dlc "$OUT/f/$G.dlc" --input_list "$CAL" --output_dlc "$OUT/q/$G.dlc" \
    --act_bitwidth 16 --weights_bitwidth "$WB" --bias_bitwidth 32 --use_per_channel_quantization > "$OUT/$G.quant.log" 2>&1
rm -rf "$OUT/f"
echo "$OUT/q/$G.dlc"
