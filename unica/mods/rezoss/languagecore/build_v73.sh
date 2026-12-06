#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 ssch71
#
# Turn the stock Samsung Language Core 2.0.00.4 APK (ss_llm_1b, QNN HTP V75
# context) into an SM8550 (Hexagon V73) build:
#   1. rebuild the weights from the stock context with a fixed offset recipe
#   2. rebuild prefill/decode graphs as ONNX with the exact stock graph I/O
#   3. calibrate, quantize (A16/W8) and compile one weight-shared V73 context
#   4. swap the context and the QNN runtime (V73 stub/skel) inside the APK
# The Java/Kotlin code and every other asset of the stock APK stay untouched.
#
# usage: build_v73.sh STOCK_APK OUTPUT_APK
set -euo pipefail
: "${SRC_DIR:?Source buildenv.sh <target> first}"
IN=$(realpath "$1"); OUT=$(realpath -m "$2")
[[ ! -e "$OUT" ]] || { echo "Refusing existing output: $OUT" >&2; exit 1; }
HERE=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd); T=$HERE/tools
STOCK_SHA=d6a83cd78e01f2d534466296dbeb76e1d089978e190f63ece3506adae3dc701c
MODEL=assets/ssgen/models/qnn_1105_mp_embed_8_0905_rel_mp_seqmse_mlr_30puc_cal_mlr_500puc_qnn_2_22_8.serialized.bin.so
GRAPHS=(bert_graph_v1_1_of_1 kv_graph_v1_1_of_1 kv_graph_v2_1_of_1)
CACHE=${LANGUAGECORE_CACHE:-$SRC_DIR/out/archived/languagecore}
PIPE_ID=$(cat "$T"/* | sha256sum | cut -c1-16)
CTX_CACHE=$CACHE/ctx-v73-$PIPE_ID.bin

echo "$STOCK_SHA  $IN" | sha256sum -c - >/dev/null || { echo "Unexpected Language Core APK (want 2.0.00.4)" >&2; exit 1; }
mkdir -p "$CACHE"
WORK=$(mktemp -d "${TMPDIR:-/tmp}/languagecore-v73.XXXXXX")
[[ "${UNICA_KEEP_TMP:-false}" == true ]] || trap 'rm -rf -- "$WORK"' EXIT
eval "$(bash "$HERE/setup_qairt.sh" "$CACHE")"
SDK=$QAIRT_SDK_ROOT

cd "$WORK"
unzip -q "$IN" "$MODEL" assets/prompts.json assets/ssgen/data/tokenizer.json assets/ssgen/data/executor_config.json \
    assets/ssgen/models/lora_flatbuffer_style_style_v2_rc1_2505.bin \
    assets/ssgen/models/lora_flatbuffer_correction_v0_14_correction_lora_pcj_1606.bin -d stock
qnn-context-binary-utility --context_binary "stock/$MODEL" --json_file ctx_info.json > /dev/null

if [[ -f "$CTX_CACHE" ]]; then
    echo "- Using cached V73 context ${CTX_CACHE##*/}"
    cp "$CTX_CACHE" ctx_v73.bin
else
    echo "- Rebuilding ss_llm_1b weights from the stock context"
    python3 "$T/ctx2hf.py" "stock/$MODEL" "$T/ssllm_recipe.json" stock/assets/ssgen/data/tokenizer.json hf
    for G in "${GRAPHS[@]}"; do
        echo "- ONNX graph $G"
        python3 "$T/build_onnx.py" hf ctx_info.json "$T/lora_xscale.json" "$G" "$WORK/onnx/$G.onnx" > /dev/null
    done
    echo "- Calibration data"
    LC_CTX_INFO=$WORK/ctx_info.json python3 "$T/calib_gen.py" onnx stock/assets/ssgen/data/tokenizer.json \
        "$T/prompts_calib.txt" "$WORK/cal" \
        stock/assets/ssgen/models/lora_flatbuffer_style_style_v2_rc1_2505.bin \
        stock/assets/ssgen/models/lora_flatbuffer_correction_v0_14_correction_lora_pcj_1606.bin > calib.log
    rm -rf hf
    for G in "${GRAPHS[@]}"; do
        echo "- Quantizing $G (A16/W8)"
        bash "$T/qnn_graph.sh" "$G" "onnx/$G.onnx" ctx_info.json "$WORK/cal/$G.txt" "$WORK/dlc" 8 > /dev/null
        rm -f "onnx/$G.onnx" "onnx/$G.onnx.data"
    done
    rm -rf cal
    cat > htp.json <<'JSON'
{
  "graphs": [{"graph_names": ["bert_graph_v1_1_of_1", "kv_graph_v1_1_of_1", "kv_graph_v2_1_of_1"], "vtcm_mb": 8, "O": 3, "fp16_relaxed_precision": 0}],
  "devices": [{"soc_model": 43, "dsp_arch": "v73", "cores": [{"core_id": 0, "perf_profile": "burst", "rpc_control_latency": 100}]}],
  "context": {"weight_sharing_enabled": true}
}
JSON
    echo "{\"backend_extensions\": {\"shared_library_path\": \"libQnnHtpNetRunExtensions.so\", \"config_file_path\": \"$WORK/htp.json\"}}" > ext.json
    echo "- Compiling the weight-shared V73 context"
    (cd dlc/q && qnn-context-binary-generator --backend libQnnHtp.so --model libQnnModelDlc.so \
        --dlc_path bert_graph_v1_1_of_1.dlc,kv_graph_v1_1_of_1.dlc,kv_graph_v2_1_of_1.dlc \
        --binary_file ctx_v73 --output_dir "$WORK" --config_file "$WORK/ext.json" --log_level error > /dev/null)
    rm -rf dlc
    cp ctx_v73.bin "$CTX_CACHE.tmp" && mv "$CTX_CACHE.tmp" "$CTX_CACHE"
fi

echo "- Checking the V73 context against the stock graph I/O"
qnn-context-binary-utility --context_binary ctx_v73.bin --json_file ctx_v73.json > /dev/null
python3 - ctx_info.json ctx_v73.json stock/assets/ssgen/data/executor_config.json executor_config.json <<'PY'
import json, sys
old, new, cfg_in, cfg_out = sys.argv[1:]
def io(p):
    out = {}
    for g in json.load(open(p))['info']['graphs']:
        g = g['info']; key = lambda t: (t['info']['name'], t['info']['dimensions'], t['info']['dataType'],
                                         t['info'].get('quantizeParams', {}).get('scaleOffset') if t['info']['dataType'] != 'QNN_DATATYPE_INT_32' else None)
        out[g['graphName']] = ([key(t) for t in g['graphInputs']], [key(t) for t in g['graphOutputs']])
    return out
a, b = io(old), io(new)
assert a.keys() == b.keys(), (a.keys(), b.keys())
import os
for g in a:
    if not os.environ.get('NLAYERS'): assert a[g] == b[g], 'I/O contract differs in ' + g
def find(o, k, acc):
    if isinstance(o, dict):
        for kk, v in o.items():
            if kk == k: acc.append(v)
            find(v, k, acc)
    elif isinstance(o, list):
        for v in o: find(v, k, acc)
    return acc
cfg = json.load(open(cfg_in)); spill = max(find(json.load(open(new)), 'spillFillBufferSize', []) + [0])
cfg['spill_buffer_size'] = max(int(cfg['spill_buffer_size']), int(spill))
json.dump(cfg, open(cfg_out, 'w'), indent=4)
print('  I/O contract identical; spill buffer', cfg['spill_buffer_size'])
PY

# The ROM AIOS backend sends ready-made ss_llm_1b prompts as type "generic";
# the stock prompt table has no template for it, so pass the content through.
python3 - stock/assets/prompts.json prompts.json <<'PY'
import json, sys
d = json.load(open(sys.argv[1], encoding='utf-8'))
for e in d['prompts']:
    if e.get('model') != 'Sllm': continue
    e.setdefault('generic', '%s')
    # One UI 9 Smart Suggestions sends "reply_config", which 2.0.00.4 resolves
    # to suggested_replies_v2 {short,long}; the 1B table lacks it, so reuse
    # the stock "reply" template (same Others:/User: dialogue).
    if e.get('reply'):
        e.setdefault('suggested_replies_v2', {'short': e['reply'], 'long': e['reply']})
json.dump(d, open(sys.argv[2], 'w', encoding='utf-8'), ensure_ascii=False, indent=2)
PY

# SSNeuralCore only enables LoRA scenarios (typo, tone, smart reply, ...) on an
# allow-list of ro.soc.model values (SM8650, SM8750, s5e9945, MT6989); on
# SM8550 initSSNeuralCore logs "Device is not supported" and every
# updateScenarioAdapterConfiguration fails ("SLLM init failed"). The library
# honours SSNEURAL_FORCE_DEVICE=1, which an app process cannot set, so turn the
# getenv() check (cbz x0) into an unconditional branch to that bypass.
python3 - "$IN" "$WORK/libSSNeuralCoreVNDK.so" <<'PY'
import sys, zipfile
src, out = sys.argv[1], sys.argv[2]
b = bytearray(zipfile.ZipFile(src).read('lib/arm64-v8a/libSSNeuralCoreVNDK.so'))
OFF, OLD, NEW = 0xc593c4, bytes.fromhex('a00000b4'), bytes.fromhex('de000014')  # cbz x0,+0x14 -> b +0x378
assert bytes(b[OFF:OFF + 4]) == OLD, 'libSSNeuralCoreVNDK.so: chipset check not found'
b[OFF:OFF + 4] = NEW
open(out, 'wb').write(b)
print('  Patched SSNeuralCore chipset allow-list')
PY

echo "- Repacking the APK"
python3 - "$IN" "$WORK" "$SDK" "$MODEL" <<'PY'
import sys, zipfile, shutil
from pathlib import Path
src, work, sdk, model = sys.argv[1], Path(sys.argv[2]), Path(sys.argv[3]), sys.argv[4]
A = sdk / 'lib/aarch64-android'
repl = {model: work / 'ctx_v73.bin',
        'assets/ssgen/data/executor_config.json': work / 'executor_config.json',
        'assets/prompts.json': work / 'prompts.json',
        'lib/arm64-v8a/libQnnHtp.so': A / 'libQnnHtp.so',
        'lib/arm64-v8a/libQnnSystem.so': A / 'libQnnSystem.so',
        'lib/arm64-v8a/libSSNeuralCoreVNDK.so': work / 'libSSNeuralCoreVNDK.so'}
add = {'lib/arm64-v8a/libQnnHtpV73Stub.so': A / 'libQnnHtpV73Stub.so',
       'assets/ssgen/libs/libQnnHtpV73Skel.so': sdk / 'lib/hexagon-v73/unsigned/libQnnHtpV73Skel.so'}
def fresh(n, like=None):
    zi = zipfile.ZipInfo(n, date_time=like.date_time if like else (1980, 1, 1, 0, 0, 0))
    zi.compress_type = like.compress_type if like else zipfile.ZIP_STORED
    if like: zi.external_attr = like.external_attr
    return zi
with zipfile.ZipFile(src) as z, zipfile.ZipFile(work / 'unsigned.apk', 'w', allowZip64=True) as o:
    for info in z.infolist():
        n = info.filename
        if n.startswith('META-INF/') and n.upper().endswith(('.SF', '.RSA', '.DSA', '.EC', 'MANIFEST.MF')): continue
        p = repl.get(n)
        with (p.open('rb') if p else z.open(info)) as a, o.open(fresh(n, info), 'w', force_zip64=False) as b:
            shutil.copyfileobj(a, b, 1 << 20)
    for n, p in add.items():
        with p.open('rb') as a, o.open(fresh(n), 'w', force_zip64=False) as b: shutil.copyfileobj(a, b, 1 << 20)
PY
[[ -z "${LC_STOP_BEFORE_SIGN:-}" ]] || { cp unsigned.apk "$OUT"; echo "- Unsigned test output $OUT"; exit 0; }
CERT=aosp; ${ROM_IS_OFFICIAL:-false} && CERT=unica
zipalign -f -P 16 4 unsigned.apk aligned.apk
apksigner sign --key "$SRC_DIR/security/${CERT}_platform.pk8" --cert "$SRC_DIR/security/${CERT}_platform.x509.pem" --out "$OUT" aligned.apk
apksigner verify "$OUT"
zipalign -c -P 16 4 "$OUT"
echo "- Built $OUT"
