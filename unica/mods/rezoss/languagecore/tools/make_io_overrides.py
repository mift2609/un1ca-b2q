#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 ssch71
# Emit an AIMET-style quantization override file that pins every graph input/
# output encoding to the stock 2.0.00.4 context, so the new V73 context keeps
# the exact I/O contract the Language Core native runtime expects.
import json, sys
ctx_info, gname, out = sys.argv[1:4]
G = {g['info']['graphName']: g['info'] for g in json.load(open(ctx_info))['info']['graphs']}[gname]
BITS = {'QNN_DATATYPE_UFIXED_POINT_8': 8, 'QNN_DATATYPE_UFIXED_POINT_16': 16}
enc = {}
for t in G['graphInputs'] + G['graphOutputs']:
    i = t['info']; b = BITS.get(i['dataType'])
    if not b: continue
    so = i['quantizeParams']['scaleOffset']
    enc[i['name']] = [{'bitwidth': b, 'scale': so['scale'], 'offset': so['offset'], 'dtype': 'int', 'is_symmetric': 'False'}]
json.dump({'activation_encodings': enc, 'param_encodings': {}}, open(out, 'w'), indent=1)
print(len(enc), 'pinned encodings')
