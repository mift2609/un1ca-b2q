#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 ssch71
#
# Turn the stock Samsung Language Core 2.0.00.4 APK (ss_llm_1b, QNN HTP V75
# context) into an SM8550 (Hexagon V73) build:
#   1. rebuild the weights from the stock context with a fixed offset recipe
#   2. rebuild prefill/decode graphs as ONNX with the exact stock graph I/O
#   3. calibrate, quantize (A16/W8, MLP gate/up W4, 8-bit embedding table as in the
#      stock mixed-precision context) and compile one weight-shared V73 context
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
# LC_MLP_BITS=8 keeps the MLP gate/up weights at W8 (embedding table stays 8-bit).
MLP_BITS=${LC_MLP_BITS:-4}
PIPE_ID=$( (cat "$T"/*; echo "mlp$MLP_BITS") | sha256sum | cut -c1-16)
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
        echo "- Quantizing $G (A16/W8, MLP gate/up W$MLP_BITS)"
        bash "$T/qnn_graph.sh" "$G" "onnx/$G.onnx" ctx_info.json "$WORK/cal/$G.txt" "$WORK/dlc" 8 "$MLP_BITS" > /dev/null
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
# One UI 9 Smart Suggestions (keyboard AI reply) asks for type "reply_config",
# which 2.0.00.4 resolves to suggested_replies_v2 {short,long}. The 1B table
# lacks it ("Not supported task"), so point both lengths at the stock "reply"
# template, which already takes the same "Others:/User:" dialogue.
python3 - stock/assets/prompts.json prompts.json <<'PY'
import json, sys
d = json.load(open(sys.argv[1], encoding='utf-8'))
for e in d['prompts']:
    if e.get('model') != 'Sllm': continue
    e.setdefault('generic', '%s')
    if e.get('reply'):
        e.setdefault('suggested_replies_v2', {'short': e['reply'], 'long': e['reply']})
    # "summarize" reads summarization.{call,note,voice_recorder,title,keywords};
    # the 1B table has none. Use the layout the ss_llm_1b summary data uses.
    T = '[{<(Task)>}]\n%s\n\n[{<(Input)>}]\n%%s\n\n[{<(Summary)>}]\n'
    # summarization.call (Call Assistant and Voice Recorder) asks for the
    # "Keywords:/Summary:" layout those apps parse; {NUM} is count_of_summary_lines.
    S = {'ko': ('통화 내용을 {NUM}줄로 요약하고 핵심 키워드 2개를 뽑는다.', '입력 내용을 간략하게 요약한다.',
                '입력 내용에 어울리는 짧은 제목을 만든다.', '입력 내용의 핵심 키워드를 쉼표로 나열한다.'),
         'en': ('Summarize the call in {NUM} lines and pick 2 keywords.', 'Summarize the input briefly.',
                'Write a short title for the input.', 'List the key keywords of the input, separated by commas.')}
    if e.get('language') in S:
        c, n, t, k = (T % x for x in S[e['language']])
        e.setdefault('summarization', {'call': c, 'voice_recorder': c, 'note': n, 'title': t, 'keywords': k})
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

# The FUNCTION_INFO manifest meta-data is what SamsungAiCore checks before it
# routes a feature here (FunctionInfoUtil.getFeatureSupportStatus); 2.0.00.4
# only lists ToneConversion/Correction/SmartReply/Suggestion, so Summary was
# UNSUPPORTED_FEATURE. Advertise Summary (prompts exist for ko/en)
# by rewriting the binary manifest's UTF-16 string pool.
python3 - "$IN" "$WORK/AndroidManifest.xml" <<'PY'
import sys, zipfile, struct, json
src, out = sys.argv[1], sys.argv[2]
b = zipfile.ZipFile(src).read('AndroidManifest.xml')
assert struct.unpack_from('<HHI', b, 0)[0] == 0x0003
p = 8
t, hs, sz, cnt, scnt, flags, sstart, stystart = struct.unpack_from('<HHIIIIII', b, p)
assert t == 0x0001 and scnt == 0 and not flags & 0x100, 'unexpected string pool'
offs = struct.unpack_from('<%dI' % cnt, b, p + 28)
def rd(o):
    q = p + sstart + o; n = struct.unpack_from('<H', b, q)[0]; q += 2
    if n & 0x8000: n = ((n & 0x7fff) << 16) | struct.unpack_from('<H', b, q)[0]; q += 2
    return b[q:q + 2 * n].decode('utf-16le')
strs = [rd(o) for o in offs]
key = 'com.samsung.android.offline.languagemodel.FUNCTION_INFO'
assert key in strs
idx = [i for i, s in enumerate(strs) if s.lstrip().startswith('[') and '"supportFunction"' in s]
assert len(idx) == 1, 'FUNCTION_INFO value not found'
i = idx[0]
info = json.loads(strs[i])
for e in info:
    # Call Assistant's OnDeviceFunctionChecker only looks at the first entry of
    # a HashMap keyed by language, so every entry has to list Summary.
    if 'Summary' not in e['supportFunction']:
        e['supportFunction'].append('Summary')
strs[i] = json.dumps(info, indent=4)
pool = bytearray(); newoffs = []
for s in strs:
    newoffs.append(len(pool)); e = s.encode('utf-16le'); n = len(e) // 2
    pool += struct.pack('<H', n) if n < 0x8000 else struct.pack('<HH', 0x8000 | (n >> 16), n & 0xffff)
    pool += e + b'\0\0'
while len(pool) % 4: pool += b'\0'
hdr = struct.pack('<HHIIIIII', 1, 28, 28 + 4 * cnt + len(pool), cnt, 0, flags, 28 + 4 * cnt, 0)
chunk = hdr + struct.pack('<%dI' % cnt, *newoffs) + pool
rest = b[p + sz:]
nb = bytearray(struct.pack('<HHI', 3, 8, 8 + len(chunk) + len(rest)) + chunk + rest)
open(out, 'wb').write(nb)
print('  FUNCTION_INFO: Summary added for', [e['language'] for e in info if 'Summary' in e['supportFunction']])
PY

# libsnap_qnn.so (QNN 2.22 client) cannot read the BinaryInfo V3 that the 2.52
# libQnnSystem.so reports ("Unrecognized system context binary info version",
# then SIGSEGV in SnapQnnTvmModelRuntime::deserialize). Ship a small shim as
# libQnnSystem.so that rewrites it to BinaryInfo V2 / GraphInfo V1, and the real
# library as libQnnSysRl.so (SONAME renamed so the linker never confuses them).
# libsllm-native (QCGenAICoreImpl::inference) only runs a hard-coded set of
# operations: correction, style, smart_reply, health, extraction_schedule,
# extraction_4w and custom; anything else is "Not supported operation". The
# Java side is patched below to send reply_config as smart_reply and
# summarize/generic as health (Samsung Health suggestions are not used on
# these). "health" gets the summary LoRA for Korean (lora/summary_ko_v8.npz:
# r32 q/k/v/o trained by ssch71 on call/recording/note summaries in the
# "Keywords:/Summary:" layout, already quantized to the context's LoRA input
# encodings) and an all-zero LoRA, i.e. the plain ss_llm_1b weights, elsewhere.
echo "- Pointing the health operation at the summary LoRA"
python3 - "$IN" ctx_info.json "$WORK/lora_rezoss_base.bin" <(unzip -p "$IN" assets/ssgen/data/lora_config.json) "$WORK/lora_config.json" \
    "$HERE/lora/summary_ko_v8.npz" "$WORK/lora_rezoss_summary.bin" <<'PY'
import sys, json, re, struct, zipfile
import numpy as np
src_apk, ctx_info, out_lora, cfg_in, cfg_out, sum_npz, out_sum = sys.argv[1:8]
z = zipfile.ZipFile(src_apk)
b = bytearray(z.read('assets/ssgen/models/lora_flatbuffer_ko_v0_12_smartreply_rel_expdt_1107.bin'))
g = json.load(open(ctx_info))['info']['graphs'][0]['info']['graphInputs']
qp = {t['info']['name']: t['info']['quantizeParams']['scaleOffset'] for t in g}
u32 = lambda o: struct.unpack_from('<I', b, o)[0]
i32 = lambda o: struct.unpack_from('<i', b, o)[0]
u16 = lambda o: struct.unpack_from('<H', b, o)[0]
def table(t):
    vt = t - i32(t); return [u16(vt + 4 + 2 * k) for k in range((u16(vt) - 4) // 2)]
ref = lambda a: a + u32(a)
def s(a): a = ref(a); return bytes(b[a + 4:a + 4 + u32(a)]).decode('latin1')
root = u32(0); vec = ref(root + table(root)[0]); n = 0
tensors = []
for k in range(u32(vec)):
    t = ref(vec + 4 + 4 * k); fo = table(t); tensors.append((s(t + fo[0]), ref(t + fo[2])))
summ = bytearray(b); q = np.load(sum_npz); ns = 0
for name, d in tensors:
    if name not in q.files: continue
    u = q[name].astype('<u2').ravel(); assert u.size * 2 == u32(d), name
    summ[d + 4:d + 4 + u.size * 2] = u.tobytes(); ns += 1
assert ns == len(q.files) == 8 * 28, ns
open(out_sum, 'wb').write(summ)
for name, d in tensors:
    m = re.match(r'([qkvo])_lora_d_(\d+)_B$', name)
    if not m: continue
    zero = -qp[f'{m.group(1)}_lora_B_weights_d_{m.group(2)}']['offset']
    assert 0 <= zero <= 65535
    cnt = u32(d) // 2
    b[d + 4:d + 4 + 2 * cnt] = np.full(cnt, zero, np.uint16).tobytes(); n += 1
assert n == 4 * 28, n
open(out_lora, 'wb').write(b)
cfg = json.load(open(cfg_in, encoding='utf-8'))
assert set(cfg['health']) == set(cfg['smart_reply'])
cfg['health'] = {l: 'lora_rezoss_summary.bin' if l == 'ko' else 'lora_rezoss_base.bin' for l in cfg['health']}
json.dump(cfg, open(cfg_out, 'w', encoding='utf-8'), ensure_ascii=False)
print(f'  "health": summary LoRA ({ns} tensors) for ko, zero LoRA ({n} B tensors) otherwise')
PY

# 2.0.00.4 only splits the answer into separate replies for type "reply";
# "reply_config" (One UI 9 Smart Suggestions) got the whole multi-line answer
# as one suggestion. Route reply_config through the same split/dedupe branch
# (PostProcessManager in classes2.dex), as the 3B Language Core does.
# The same class also gets the call-summary layout fix (see below).
echo "- Patching reply_config post-processing"
APKTOOL_JAR=${APKTOOL_JAR:-${TOOLS_DIR:-$SRC_DIR/out/tools}/bin/apktool.jar}
[[ -f "$APKTOOL_JAR" ]] || { echo "apktool.jar not found ($APKTOOL_JAR)" >&2; exit 1; }
mkdir -p dex && unzip -q -o "$IN" AndroidManifest.xml classes2.dex -d dex
python3 - dex <<'PY'
import sys, zipfile
d = sys.argv[1]
with zipfile.ZipFile(f'{d}/mini.apk', 'w') as z:
    z.writestr('AndroidManifest.xml', open(f'{d}/AndroidManifest.xml', 'rb').read())
    z.writestr('classes.dex', open(f'{d}/classes2.dex', 'rb').read())
PY
java -jar "$APKTOOL_JAR" d -r -f -o dex/src dex/mini.apk > /dev/null
python3 - dex/src/smali/com/samsung/android/offline/languagemodel/policy/PostProcessManager.smali <<'PY'
import re, sys
p = sys.argv[1]; s = open(p).read()
T = 'Lcom/samsung/android/offline/languagemodel/data/Type;'
m = re.findall(r'(\n    sget-object (v\d+), ' + re.escape(T) + r'->reply:' + re.escape(T)
               + r'\n\n    if-ne (v\d+), \2, (:cond_\w+)\n)', s)
assert len(m) == 1, 'PostProcessManager: reply split branch not found'
blk, r, a, _ = m[0]
s = s.replace(blk, f'\n    sget-object {r}, {T}->reply_config:{T}\n\n    if-eq {a}, {r}, :rezoss_split_replies\n'
              + blk + '\n    :rezoss_split_replies\n')
# Call summaries: rebuild the "Keywords:/Summary:" layout when the model skips
# it (PromptFit.fixSummary, added below), before any other post-processing.
M = '.method public final runPostProcess(Ljava/lang/String;'
i = s.index(M); j = s.index('    const-string v0, "modelResponse"\n', i)
s = s[:j] + ('    invoke-static {p1, p2, p3}, Lcom/samsung/android/offline/languagemodel/rezoss/PromptFit;'
             '->fixSummary(Ljava/lang/String;Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/String;\n\n'
             '    move-result-object p1\n\n') + s[j:]
open(p, 'w').write(s)
PY
python3 - dex/src/smali/com/samsung/android/offline/languagemodel/engine/sllm/SLLM.smali <<'PY'
import re, sys
p = sys.argv[1]; s = open(p).read()
C = 'Lcom/samsung/android/offline/languagemodel/engine/sllm/SLLM;'
def sub(old, new):
    global s
    assert s.count(old) == 1, 'SLLM.getNativeType: ' + old
    s = s.replace(old, new)
# reply_config -> smart_reply, summarize -> health
sub(f'{C}->TASK_REPLY_CONFIG:Ljava/lang/String;\n\n    goto :goto_0',
    f'{C}->TASK_REPLY:Ljava/lang/String;\n\n    goto :goto_0')
sub(f'{C}->TASK_SUMMARIZE:Ljava/lang/String;\n\n    goto :goto_0',
    f'{C}->TASK_SUGGESTION:Ljava/lang/String;\n\n    goto :goto_0')
# unmapped types (generic from the AIOS backend) -> health instead of name
m = re.search(r'(    packed-switch p2, :pswitch_data_0\n\n)    invoke-virtual \{p1\}, Ljava/lang/Object;->toString\(\)Ljava/lang/String;\n\n    move-result-object p0\n', s)
assert m, 'SLLM.getNativeType: default branch'
s = s[:m.start()] + m.group(1) + f'    iget-object p0, p0, {C}->TASK_SUGGESTION:Ljava/lang/String;\n' + s[m.end():]
open(p, 'w').write(s)
PY
# Language Core copies assets/ssgen/data (lora_config.json, ...) into its data
# directory once and only recopies when the saved model version changes, so a
# phone that ever ran the stock 2.0.00.04 kept the stock LoRA mapping. Tag the
# version with the patched data so every changed build refreshes the copy.
DATA_TAG=$(cat "$WORK/lora_config.json" "$WORK/lora_rezoss_summary.bin" | sha256sum | cut -c1-10)
python3 - dex/src/smali/com/samsung/android/offline/languagemodel/engine/sllm/SLLMUtil.smali "$DATA_TAG" <<'PY'
import sys
p, tag = sys.argv[1:3]; s = open(p).read()
old = 'const-string v0, "2.0.00.04"\n'
assert s.count(old) == 2, 'SLLMUtil: model version ' + str(s.count(old))
s = s.replace(old, f'const-string v0, "2.0.00.04-rz{tag}"\n')
open(p, 'w').write(s)
PY
echo "  Model data version tagged 2.0.00.04-rz$DATA_TAG"
# Summaries: fit long call transcripts into the 384-token prompt instead of
# failing with "Input is too long" (java/.../rezoss/PromptFit.java).
ASDK=${ANDROID_HOME:-$HOME/Android/Sdk}
D8=$(find "$ASDK/build-tools" -mindepth 2 -maxdepth 2 -name d8 2>/dev/null | sort -V | tail -1)
ANDROID_JAR=$(find "$ASDK/platforms" -mindepth 2 -maxdepth 2 -name android.jar 2>/dev/null | sort -V | tail -1)
[[ -x "$D8" && -f "$ANDROID_JAR" ]] || { echo "Android SDK d8/android.jar not found under $ASDK" >&2; exit 1; }
mkdir -p dex/fit/classes dex/fit/dex
javac -encoding UTF-8 -source 8 -target 8 -Xlint:-options -d dex/fit/classes \
    "$HERE/java/com/samsung/android/offline/languagemodel/rezoss/PromptFit.java"
mapfile -t FIT_CLASSES < <(find dex/fit/classes -name '*.class')
"$D8" --min-api 30 --lib "$ANDROID_JAR" --output dex/fit/dex "${FIT_CLASSES[@]}"
python3 - dex/fit <<'PY'
import sys, zipfile
d = sys.argv[1]
with zipfile.ZipFile(f'{d}/fit.apk', 'w') as z:
    z.writestr('AndroidManifest.xml', open('dex/AndroidManifest.xml', 'rb').read())
    z.writestr('classes.dex', open(f'{d}/dex/classes.dex', 'rb').read())
PY
java -jar "$APKTOOL_JAR" d -r -f -o dex/fit/src dex/fit/fit.apk > /dev/null
cp -r dex/fit/src/smali/com/samsung/android/offline/languagemodel/rezoss \
    dex/src/smali/com/samsung/android/offline/languagemodel/
python3 - dex/src/smali/com/samsung/android/offline/languagemodel/OndevicePack.smali <<'PY'
import sys
p = sys.argv[1]; s = open(p).read()
C = 'Lcom/samsung/android/offline/languagemodel/OndevicePack;'
old = (f'    invoke-direct/range {{p0 .. p0}}, {C}->loadModel()V\n\n'
       f'    invoke-virtual/range {{p0 .. p0}}, {C}->getModelEngine()')
assert s.count(old) == 1, 'OndevicePack.inference: token check not found'
glue = ('    move-object/from16 v0, p0\n\n'
        '    invoke-static {v0, v15, v13}, Lcom/samsung/android/offline/languagemodel/rezoss/PromptFit;'
        '->fit(Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;)V\n\n')
s = s.replace(old, old.split('\n\n')[0] + '\n\n' + glue + old.split('\n\n')[1])
open(p, 'w').write(s)
PY
java -jar "$APKTOOL_JAR" b -o dex/rebuilt.apk dex/src > /dev/null
unzip -p dex/rebuilt.apk classes.dex > "$WORK/classes2.dex"

echo "- Building the libQnnSystem shim"
if ! command -v ld.lld >/dev/null || ! command -v clang >/dev/null; then
    sudo apt-get install -yq clang lld >&2
fi
bash "$HERE/qnnsys_shim/build.sh" "$SDK/include" "$WORK/libQnnSystem.so"
python3 - "$SDK/lib/aarch64-android/libQnnSystem.so" "$WORK/libQnnSysRl.so" <<'PY'
import sys, struct
b = bytearray(open(sys.argv[1], 'rb').read())
shoff, = struct.unpack_from('<Q', b, 0x28); shentsize, shnum = struct.unpack_from('<HH', b, 0x3a)
secs = [struct.unpack_from('<IIQQQQIIQQ', b, shoff + i * shentsize) for i in range(shnum)]
dyn = [s for s in secs if s[1] == 6][0]          # SHT_DYNAMIC
dynstr = secs[dyn[6]]                            # sh_link -> .dynstr
soname = None
for off in range(dyn[4], dyn[4] + dyn[5], 16):
    tag, val = struct.unpack_from('<qQ', b, off)
    if tag == 14: soname = dynstr[4] + val      # DT_SONAME
old, new = b'libQnnSystem.so\0', b'libQnnSysRl.so\0\0'
assert soname is not None and bytes(b[soname:soname + len(old)]) == old, 'libQnnSystem.so: SONAME not found'
b[soname:soname + len(new)] = new
open(sys.argv[2], 'wb').write(b)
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
        'lib/arm64-v8a/libQnnSystem.so': work / 'libQnnSystem.so',
        'lib/arm64-v8a/libSSNeuralCoreVNDK.so': work / 'libSSNeuralCoreVNDK.so',
        'AndroidManifest.xml': work / 'AndroidManifest.xml',
        'assets/ssgen/data/lora_config.json': work / 'lora_config.json',
        'classes2.dex': work / 'classes2.dex'}
add = {'lib/arm64-v8a/libQnnHtpV73Stub.so': A / 'libQnnHtpV73Stub.so',
       'lib/arm64-v8a/libQnnSysRl.so': work / 'libQnnSysRl.so',
       'assets/ssgen/models/lora_rezoss_base.bin': work / 'lora_rezoss_base.bin',
       'assets/ssgen/models/lora_rezoss_summary.bin': work / 'lora_rezoss_summary.bin',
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
