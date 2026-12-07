#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Add the Rezoss text backend classes to the AIOS V73 base APK (no model weights)."""
from pathlib import Path
from zipfile import ZipFile, ZIP_STORED
import struct, sys
base, stage = map(Path, sys.argv[1:3])
def classes(b):
    ss, so, ts, to = struct.unpack_from('<IIII', b, 56); cs, co = struct.unpack_from('<II', b, 96)
    def string(i):
        o = struct.unpack_from('<I', b, so + 4 * i)[0]
        while b[o] & 128: o += 1
        o += 1
        return b[o:b.index(0, o)].decode(errors='replace')
    types = [string(struct.unpack_from('<I', b, to + 4 * i)[0]) for i in range(ts)]
    return {types[struct.unpack_from('<I', b, co + 32 * i)[0]] for i in range(cs)}
with ZipFile(base) as src, ZipFile(stage / 'manifest.apk') as manifest, ZipFile(stage / 'unsigned.apk', 'x', compression=ZIP_STORED) as dst:
    seen = classes(src.read('classes.dex'))
    assert 'Lio/mesalabs/rezoss/nudge/TextBackend;' not in seen
    for info in src.infolist():
        # The Qwen3 ExecuTorch runner is gone; local generation uses Samsung Language Core.
        if info.filename == 'lib/arm64-v8a/libnudge_runner.so': continue
        if info.filename.startswith('META-INF/') or (info.filename.startswith('classes') and info.filename.endswith('.dex') and info.filename != 'classes.dex'): continue
        dst.writestr(info, manifest.read('AndroidManifest.xml') if info.filename == 'AndroidManifest.xml' else src.read(info))
    for i, p in enumerate(sorted((stage / 'dex').glob('classes*.dex')), 2):
        data = p.read_bytes(); names = classes(data); dup = seen & names
        assert not dup, sorted(dup)
        seen.update(names); dst.writestr('classes' + str(i) + '.dex', data)
assert 'Lio/mesalabs/rezoss/nudge/TextBackend;' in seen
print('DEX inventory verified:', len(seen), 'unique classes')
