#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 ssch71
#
# Rebuild the ss_llm_1b weights (Samsung Language Core 2.0.00.4) as a HF Llama
# checkpoint straight from the stock QNN context binary, using a recipe that
# holds only offsets/scales. No simulator, no QNN SDK needed.
#
# usage: ctx2hf.py CTX_BIN RECIPE.json TOKENIZER.json OUT_DIR
import json, os, sys, shutil
import numpy as np
from safetensors.numpy import save_file

ctx_p, recipe_p, tok_p, out = sys.argv[1:5]
ctx = np.memmap(ctx_p, dtype=np.uint8, mode='r')
R = json.load(open(recipe_p))

def lay(I, O):
    ob = (O + 31) // 32; i = np.arange(I)[:, None]; o = np.arange(O)[None]
    return ((i // 32) * ob + o // 32) * 1024 + ((i % 32) // 4) * 128 + (o % 32) * 4 + i % 4

def dec(c):
    r = np.asarray(ctx[c['w']:c['w'] + c['wn']]); I, O = c['I'], c['O']
    if c['is4']:
        lo = (r & 15).astype(np.int8); hi = (r >> 4).astype(np.int8); lo[lo > 7] -= 16; hi[hi > 7] -= 16
        v = np.concatenate([lo.reshape(-1, 128), hi.reshape(-1, 128)], 1).ravel().astype(np.float32)
    else:
        v = r.view(np.int8).astype(np.float32)
    Op = max(O, (len(v) // I) // 32 * 32)
    return v[lay(I, Op)][:, :O]

def f16(c):
    u = np.asarray(ctx[c['p']:c['p'] + c['pn']]).view(np.uint32).reshape(-1, 4, 32); O = c['O']
    cc = np.arange(O) % 32; h = np.arange(O) // 32; sl = cc // 2 + 16 * (cc % 2)
    row = np.where(sl < 16, 0, 2); i = sl % 16
    a = u[h, row, 2 * i].astype(np.uint32); b = u[h, row, 2 * i + 1].astype(np.uint32)
    return ((a & 0xFC00) | (b & 0x3FF)).astype(np.uint16).view(np.float16).astype(np.float32)

def chunk(c):
    W = dec(c) * f16(c)[None] * c['m']
    if c['sl']: W = W[:, c['sl'][0]:c['sl'][1]]
    return W

sd = {}
e = R['embed']
emb = np.asarray(ctx[e['offset']:e['offset'] + e['rows'] * e['cols']]).reshape(e['rows'], e['cols'])
sd['model.embed_tokens.weight'] = ((emb.astype(np.float32) - e['zp']) * e['scale']).astype(np.float16)
for name, cols in R['tensors'].items():
    W = np.concatenate([chunk(c) for c in cols], 1)          # [in, out]
    sd[name] = np.ascontiguousarray(W.T).astype(np.float16)  # HF [out, in]
for name, n in R['norms'].items():
    g = np.concatenate([np.asarray(ctx[o:o + 4 * k]).view(np.float32) for o, k in n['segs']])
    sd[name] = (g * n['m']).astype(np.float16)
os.makedirs(out, exist_ok=True)
save_file(sd, os.path.join(out, 'model.safetensors'), metadata={'format': 'pt', 'author': 'ssch71'})
cfg = dict(architectures=['LlamaForCausalLM'], model_type='llama', hidden_size=1440, intermediate_size=3840, num_hidden_layers=28,
           num_attention_heads=18, num_key_value_heads=18, head_dim=80, vocab_size=96000, max_position_embeddings=2048, rope_theta=10000.0,
           rms_norm_eps=1e-6, hidden_act='silu', tie_word_embeddings=False, eos_token_id=13, torch_dtype='float16',
           attention_bias=False, mlp_bias=False)
json.dump(cfg, open(os.path.join(out, 'config.json'), 'w'), indent=1)
shutil.copy(tok_p, os.path.join(out, 'tokenizer.json'))
print('wrote', len(sd), 'tensors to', out)
