# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 ssch71
# Samsung Language Core 2.0.00.4 LoRA flatbuffer (lora_*.bin) -> float graph inputs
import json, os, re, struct
import numpy as np

def _parse(path):
    b = open(path, 'rb').read()
    u32 = lambda o: struct.unpack_from('<I', b, o)[0]
    i32 = lambda o: struct.unpack_from('<i', b, o)[0]
    u16 = lambda o: struct.unpack_from('<H', b, o)[0]
    def table(t):
        vt = t - i32(t); return [u16(vt + 4 + 2 * k) for k in range((u16(vt) - 4) // 2)]
    ref = lambda a: a + u32(a)
    def s(a): a = ref(a); return b[a + 4:a + 4 + u32(a)].decode('latin1')
    root = u32(0); vec = ref(root + table(root)[0]); out = []
    for k in range(u32(vec)):
        t = ref(vec + 4 + 4 * k); fo = table(t); d = ref(t + fo[2])
        out.append((s(t + fo[0]), np.frombuffer(b, np.uint16, count=u32(d) // 2, offset=d + 4)))
    return out

def parse_lora(path, ctx_info=None):
    ctx_info = ctx_info or os.environ.get('LC_CTX_INFO')
    g = json.load(open(ctx_info))['info']['graphs'][0]['info']['graphInputs']
    qp = {t['info']['name']: t['info']['quantizeParams']['scaleOffset'] for t in g}
    res = {}
    for name, u in _parse(path):
        m = re.match(r'([qkvo])_lora_d_(\d+)_([AB])$', name)
        if not m: continue
        gi = f'{m.group(1)}_lora_{m.group(3)}_weights_d_{m.group(2)}'
        so = qp[gi]; res[gi] = ((u.astype(np.int64) + so['offset']) * so['scale']).astype(np.float32)
    return res
