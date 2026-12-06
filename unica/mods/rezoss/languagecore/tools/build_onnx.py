#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 ssch71
#
# Build an ONNX graph for the Samsung Language Core ss_llm_1b model that has
# exactly the same graph inputs/outputs (names, order, shapes) as one graph of
# the stock 2.0.00.4 QNN context (bert_graph_v1 / kv_graph_v1 / kv_graph_v2).
# Weights come from the HF checkpoint recovered from the stock ctx.bin.
#
# usage: build_onnx.py HF_DIR CTX_INFO_JSON LORA_XSCALE_JSON GRAPH_NAME OUT.onnx
import json, sys, os
import numpy as np
import onnx
from onnx import helper as H, TensorProto as TP, numpy_helper as NH
from safetensors import safe_open

hf, ctx_info, xscale_f, gname, out = sys.argv[1:6]
os.makedirs(os.path.dirname(os.path.abspath(out)), exist_ok=True)
graphs = {g['info']['graphName']: g['info'] for g in json.load(open(ctx_info))['info']['graphs']}
G = graphs[gname]
XS = {int(k): v for k, v in json.load(open(xscale_f)).items()}
cfg = json.load(open(os.path.join(hf, 'config.json')))
NL, D, NH_, HD, FF, V = int(os.environ.get('NLAYERS', 28)), 1440, 18, 80, 3840, 96000
EPS = cfg.get('rms_norm_eps', 1e-6)

def dims(name):
    for t in G['graphInputs'] + G['graphOutputs']:
        if t['info']['name'] == name: return t['info']['dimensions']
    raise KeyError(name)

N = dims('input_ids')[1]               # tokens processed by this graph
T = dims('attention_mask')[3]          # attention width (past + new)
P = T - N                              # past length (0 for the prefill graph)
LOGITS_N = dims('logits')[1]           # positions with logits (1 or N)

nodes, inits = [], []
st = safe_open(os.path.join(hf, 'model.safetensors'), 'np')
_c = [0]
def nm(p): _c[0] += 1; return f'{p}_{_c[0]}'
_df = open(out + '.data', 'wb'); _dname = os.path.basename(out) + '.data'
def const(arr, p='c'):
    n = nm(p); arr = np.ascontiguousarray(np.asarray(arr))
    if arr.nbytes < 4096:
        inits.append(NH.from_array(arr, n)); return n
    pad = (-_df.tell()) % 64; _df.write(b'\0' * pad); off = _df.tell(); _df.write(arr.tobytes())
    t = onnx.TensorProto(); t.name = n; t.data_type = onnx.helper.np_dtype_to_tensor_dtype(arr.dtype); t.dims.extend(arr.shape)
    t.data_location = onnx.TensorProto.EXTERNAL
    for k_, v_ in (('location', _dname), ('offset', str(off)), ('length', str(arr.nbytes))):
        e = t.external_data.add(); e.key = k_; e.value = v_
    inits.append(t); return n
_wcache = {}
def W(key, transpose=True):
    # deterministic names so every graph of the context shares identical weight tensors
    if key in _wcache: return _wcache[key]
    a = st.get_tensor(key).astype(np.float32); a = a.T.copy() if transpose else a
    n = key.replace('.', '_')
    if a.nbytes < 4096: inits.append(NH.from_array(a, n))
    else:
        pad = (-_df.tell()) % 64; _df.write(b'\0' * pad); off = _df.tell(); _df.write(a.tobytes())
        t = onnx.TensorProto(); t.name = n; t.data_type = onnx.TensorProto.FLOAT; t.dims.extend(a.shape)
        t.data_location = onnx.TensorProto.EXTERNAL
        for k_, v_ in (('location', _dname), ('offset', str(off)), ('length', str(a.nbytes))):
            e = t.external_data.add(); e.key = k_; e.value = v_
        inits.append(t)
    _wcache[key] = n; return n
def op(t, ins, p=None, **kw):
    o = nm(p or t); nodes.append(H.make_node(t, ins, [o], **kw)); return o
def shape(v): return const(np.array(v, np.int64), 'shape')

def rms(x, g_key):
    sq = op('Mul', [x, x]); m = op('ReduceMean', [sq], axes=[-1], keepdims=1)
    r = op('Sqrt', [op('Add', [m, const(np.float32(EPS))])])
    return op('Mul', [op('Div', [x, r]), W(g_key, False)])

def rope(x, cos, sin):  # x [1,H,N,80]; cos/sin [1,1,N,80]
    x1 = op('Slice', [x, const(np.array([0], np.int64)), const(np.array([40], np.int64)), const(np.array([3], np.int64))])
    x2 = op('Slice', [x, const(np.array([40], np.int64)), const(np.array([80], np.int64)), const(np.array([3], np.int64))])
    rot = op('Concat', [op('Neg', [x2]), x1], axis=3)
    return op('Add', [op('Mul', [x, cos]), op('Mul', [rot, sin])])

def heads(x):  # [1,N,1440] -> [1,18,N,80]
    return op('Transpose', [op('Reshape', [x, shape([1, N, NH_, HD])])], perm=[0, 2, 1, 3])

inputs = []
def _layer_of(n):
    import re as _re; m = _re.search(r'_d_(\d+)$|_(\d+)_h\d+_in$', n)
    return int(m.group(1) or m.group(2)) if m else -1
for t in G['graphInputs']:
    i = t['info']
    if _layer_of(i['name']) >= NL: continue
    dt = TP.INT32 if i['dataType'] == 'QNN_DATATYPE_INT_32' else TP.FLOAT
    inputs.append(H.make_tensor_value_info(i['name'], dt, i['dimensions']))
outputs_map = {}

ids = 'input_ids'
emb = op('Gather', [W('model.embed_tokens.weight', False), ids], axis=0)      # [1,N,1440]
h = emb
cos = op('Concat', ['position_ids_cos', 'position_ids_cos'], axis=3)
sin = op('Concat', ['position_ids_sin', 'position_ids_sin'], axis=3)
mask = 'attention_mask'                                                        # [1,1,N,T] additive
scale = const(np.float32(1.0 / np.sqrt(HD)))

for L in range(NL):
    pre = f'model.layers.{L}.'
    x = rms(h, pre + 'input_layernorm.weight')
    xs = op('Mul', [x, const(np.float32(XS[L]))])                              # LoRA input domain
    def proj(p):
        base = op('MatMul', [x, W(pre + f'self_attn.{p}_proj.weight')])
        lo = op('MatMul', [op('MatMul', [xs, f'{p}_lora_A_weights_d_{L}']), f'{p}_lora_B_weights_d_{L}'])
        return op('Add', [base, lo])
    q = rope(heads(proj('q')), cos, sin)
    kp, vp = proj('k'), proj('v')                                              # [1,N,1440]
    ax2 = const(np.array([2], np.int64))
    kh_l, vh_l = [], []
    for hh in range(NH_):
        a0, a1 = const(np.array([hh * HD], np.int64)), const(np.array([(hh + 1) * HD], np.int64))
        kh = op('Reshape', [op('Slice', [kp, a0, a1, ax2]), shape([1, 1, N, HD])])   # [1,1,N,80]
        kh = rope(kh, cos, sin)
        khT = op('Transpose', [kh], perm=[0, 1, 3, 2])                          # [1,1,80,N]
        vh = op('Reshape', [op('Slice', [vp, a0, a1, ax2]), shape([1, 1, N, HD])])
        outputs_map[f'past_key_{L}_h{hh}_out'] = khT
        outputs_map[f'past_value_{L}_h{hh}_out'] = vh
        kh_l.append(op('Concat', [f'past_key_{L}_h{hh}_in', khT], axis=3) if P > 0 else khT)
        vh_l.append(op('Concat', [f'past_value_{L}_h{hh}_in', vh], axis=2) if P > 0 else vh)
    kall = op('Concat', kh_l, axis=1)                                         # [1,18,80,T]
    vall = op('Concat', vh_l, axis=1)                                         # [1,18,T,80]
    s = op('Add', [op('Mul', [op('MatMul', [q, kall]), scale]), mask])
    a = op('MatMul', [op('Softmax', [s], axis=3), vall])                        # [1,18,N,80]
    a = op('Reshape', [op('Transpose', [a], perm=[0, 2, 1, 3]), shape([1, N, D])])
    o = op('MatMul', [a, W(pre + 'self_attn.o_proj.weight')])
    o = op('Add', [o, op('MatMul', [op('MatMul', [a, f'o_lora_A_weights_d_{L}']), f'o_lora_B_weights_d_{L}'])])
    h = op('Add', [h, o])
    x2 = rms(h, pre + 'post_attention_layernorm.weight')
    g = op('MatMul', [x2, W(pre + 'mlp.gate_proj.weight')])
    u = op('MatMul', [x2, W(pre + 'mlp.up_proj.weight')])
    act = op('Mul', [op('Mul', [g, op('Sigmoid', [g])]), u])
    h = op('Add', [h, op('MatMul', [act, W(pre + 'mlp.down_proj.weight')])])
    print('layer', L, flush=True)

if LOGITS_N != N:   # only the last position carries logits
    h = op('Slice', [h, const(np.array([N - 1], np.int64)), const(np.array([N], np.int64)), const(np.array([1], np.int64))])
hf_ = rms(h, 'model.norm.weight')
outputs_map['logits'] = op('MatMul', [hf_, W('lm_head.weight')])

outs = []
for t in G['graphOutputs']:
    i = t['info']
    if i['name'] not in outputs_map: continue
    nodes.append(H.make_node('Identity', [outputs_map[i['name']]], [i['name']]))
    outs.append(H.make_tensor_value_info(i['name'], TP.FLOAT, i['dimensions']))
graph = H.make_graph(nodes, gname, inputs, outs, inits)
model = H.make_model(graph, opset_imports=[H.make_opsetid('', 17)], producer_name='ssch71-lcv73')
model.ir_version = 8
_df.close(); onnx.save(model, out)
print('saved', out, len(nodes), 'nodes')
