#!/usr/bin/env python3
# Copyright (c) 2026 Rezoss
# SPDX-License-Identifier: GPL-3.0-or-later
"""Package unchanged donor DEX and native libraries; never modifies donor APKs."""
import argparse
import hashlib
import io
import json
from pathlib import Path
import re
import zipfile

CORE_HASH = 'c0107824ebc70d4cbde8772b23108bf0ff2547dfa4b71adb36313da42b9b854d'
SPRITE_HASH = '08780ea780bf103081c0b710c4abcaf974b99b253c4ba051ad2bcc66bd7a42cf'
RENDER_LIBS = {'libarcsoft_ai_3d_photo.arcsoft.so', 'libarcsoft_ai_3d_photo_native.so', 'libmpbase.so'}


def prepare(core, sprite, output):
    output.mkdir(parents=True, exist_ok=True)
    ledger = {}
    payload = {}
    for role, path, expected in [('core', core, CORE_HASH), ('sprite', sprite, SPRITE_HASH)]:
        if hashlib.sha256(path.read_bytes()).hexdigest() != expected:
            raise ValueError(f'{role}: donor identity changed; inspect before updating the pin')
        ledger[role] = dict(sha256=expected, source=str(path.resolve()))
        with zipfile.ZipFile(path) as source:
            dex = io.BytesIO()
            with zipfile.ZipFile(dex, 'w', zipfile.ZIP_STORED) as target:
                for name in source.namelist():
                    if re.fullmatch(r'classes(?:[2-9][0-9]*)?\.dex', name):
                        target.writestr(name, source.read(name))
            payload[f'assets/{role}-code.jar'] = dex.getvalue()
            for name in source.namelist():
                if name.startswith('lib/arm64-v8a/') and (role == 'core' or Path(name).name in RENDER_LIBS):
                    data = source.read(name)
                    if name in payload and payload[name] != data:
                        raise ValueError(f'Conflicting donor library: {name}')
                    payload[name] = data
    ledger['payload'] = {name: dict(bytes=len(data), sha256=hashlib.sha256(data).hexdigest())
                         for name, data in payload.items()}
    payload['assets/donor-provenance.json'] = json.dumps(ledger, indent=2).encode()
    for name, data in payload.items():
        path = output / name
        path.parent.mkdir(parents=True, exist_ok=True)
        with path.open('xb') as stream:
            stream.write(data)
    return ledger


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('core', type=Path)
    parser.add_argument('sprite', type=Path)
    parser.add_argument('output', type=Path)
    args = parser.parse_args()
    prepare(args.core, args.sprite, args.output)
