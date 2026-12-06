#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 ssch71
#
# Calibration data for the three Language Core graphs. The float ONNX prefill
# graph is run with onnxruntime to produce real KV caches, which then feed the
# decode graphs exactly the way the on-device runtime does (cache right-aligned,
# new tokens in the last columns of the attention mask).
#
# usage: calib_gen.py ONNX_DIR TOKENIZER PROMPTS.txt OUT_DIR [LORA.bin ...]
import json, os, sys
import numpy as np
import onnxruntime as ort
from tokenizers import Tokenizer

onnx_dir, tok_path, prompts_f, out = sys.argv[1:5]
loras = sys.argv[5:]
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from lorafb import parse_lora   # Samsung LoRA flatbuffer -> {name: float array}

GN = {'bert': 'bert_graph_v1_1_of_1', 'kv1': 'kv_graph_v1_1_of_1', 'kv2': 'kv_graph_v2_1_of_1'}
NEG = -200.0
T = Tokenizer.from_file(tok_path)
prompts = [l.rstrip('\n').replace('\\n', '\n') for l in open(prompts_f, encoding='utf-8') if l.strip()]
inv = 1.0 / (10000 ** (np.arange(0, 80, 2) / 80))

def sess(g):
    so = ort.SessionOptions(); so.enable_cpu_mem_arena = False
    so.graph_optimization_level = ort.GraphOptimizationLevel.ORT_ENABLE_BASIC
    return ort.InferenceSession(os.path.join(onnx_dir, GN[g] + '.onnx'), so, providers=['CPUExecutionProvider'])

def rope(pos, d):
    a = np.asarray(pos, np.float64)[:, None] * inv[None]
    return np.cos(a).astype(np.float32).reshape(d), np.sin(a).astype(np.float32).reshape(d)

lora_sets = [None] + [parse_lora(p) for p in loras]
def lora_feed(names, shapes, ls):
    return {n: (ls[n].reshape(shapes[n]).astype(np.float32) if ls is not None and n in ls else np.zeros(shapes[n], np.float32))
            for n in names if '_lora_' in n}

os.makedirs(out, exist_ok=True)
lists = {g: [] for g in GN}
def save(g, idx, feeds):
    d = os.path.join(out, g, str(idx)); os.makedirs(d, exist_ok=True); parts = []
    for k, v in feeds.items():
        fn = os.path.join(d, k + '.raw')
        (v.astype(np.float32) if k == 'input_ids' else v).tofile(fn)   # ids as float32 for the quantizer
        parts.append(f'{k}:={fn}')
    lists[g].append(' '.join(parts))

# ---- prefill: also keeps the KV of every sample for the decode graphs
S = sess('bert'); bi = {i.name: i.shape for i in S.get_inputs()}; L = bi['input_ids'][1]
outs = [o.name for o in S.get_outputs()]
kv_store = []
idx = 0
for li, ls in enumerate(lora_sets):
    for p in prompts:
        ids = T.encode(p).ids[:L - 8]; n = len(ids); s0 = L - n
        x = np.zeros((1, L), np.int32); x[0, s0:] = ids
        m = np.full((L, L), NEG, np.float32)
        for i in range(L):
            if i < s0: m[i, i] = 0
            else: m[i, s0:i + 1] = 0
        pos = np.zeros(L); pos[s0:] = np.arange(n)
        c, s = rope(pos, bi['position_ids_cos'])
        f = {'input_ids': x, 'attention_mask': m.reshape(bi['attention_mask']), 'position_ids_cos': c, 'position_ids_sin': s}
        f.update(lora_feed(bi, bi, ls))
        r = dict(zip(outs, S.run(outs, f)))
        save('bert', idx, f); idx += 1
        nxt = int(np.argmax(r['logits'].reshape(-1)))
        kv_store.append((ids, nxt, {k: v for k, v in r.items() if k != 'logits'}, ls))
        print('prefill', idx, n, nxt, flush=True)
del S

def decode_feeds(g, ids, kv, ls, new_ids, past_n):
    """past = KV of the first past_n tokens (right-aligned), new_ids are processed now"""
    Sd = DEC[g]; di = Sd['shapes']; N = di['input_ids'][1]; W = di['attention_mask'][3]; P = W - N
    f = {'input_ids': np.array([new_ids], np.int32)}
    m = np.full((N, W), NEG, np.float32)
    for j in range(N): m[j, P - past_n:P] = 0; m[j, P:P + j + 1] = 0
    f['attention_mask'] = m.reshape(di['attention_mask'])
    c, s = rope(np.arange(past_n, past_n + N), di['position_ids_cos']); f['position_ids_cos'] = c; f['position_ids_sin'] = s
    f.update(lora_feed(di, di, ls))
    Lp = 384
    for name, shp in di.items():
        if name.startswith('past_key'):
            src = kv[name[:-3] + '_out'].reshape(80, Lp)[:, Lp - len(ids):][:, :past_n]
            z = np.zeros((80, P), np.float32); z[:, P - past_n:] = src; f[name] = z.reshape(shp)
        elif name.startswith('past_value'):
            src = kv[name[:-3] + '_out'].reshape(Lp, 80)[Lp - len(ids):][:past_n]
            z = np.zeros((P, 80), np.float32); z[P - past_n:] = src; f[name] = z.reshape(shp)
    return f

DEC = {}
for g in ('kv1', 'kv2'):
    Sd = sess(g); DEC[g] = {'shapes': {i.name: i.shape for i in Sd.get_inputs()}}; del Sd
    for k, (ids, nxt, kv, ls) in enumerate(kv_store):
        if g == 'kv1': f = decode_feeds(g, ids, kv, ls, [nxt], len(ids))
        else:
            if len(ids) < 12: continue
            f = decode_feeds(g, ids, kv, ls, ids[-8:], len(ids) - 8)
        save(g, k, f)
for g in GN:
    open(os.path.join(out, GN[g] + '.txt'), 'w').write('\n'.join(lists[g]) + '\n')
    print(g, len(lists[g]), 'samples')
