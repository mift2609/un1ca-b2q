#!/usr/bin/env python3
# Copyright (c) 2026 Rezoss
# SPDX-License-Identifier: GPL-3.0-or-later
"""Extract a kernel-bound driver set into a private temporary staging directory."""
import argparse,gzip,hashlib,json,struct,zipfile
from pathlib import Path

def sha(data): return hashlib.sha256(data).hexdigest()
p=argparse.ArgumentParser()
p.add_argument('--zip',required=True,type=Path); p.add_argument('--boot',required=True,type=Path); p.add_argument('--base',required=True,type=Path); p.add_argument('--out',required=True,type=Path)
a=p.parse_args()
try:
    boot=a.boot.read_bytes()
    if boot[:8]!=b'ANDROID!' or struct.unpack_from('<I',boot,40)[0] not in (3,4): raise ValueError('unsupported boot image')
    length=struct.unpack_from('<I',boot,8)[0]; raw=boot[4096:4096+length]
    if not length or len(raw)!=length: raise ValueError('truncated boot kernel')
    if raw[:2]==b'\x1f\x8b': raw=gzip.decompress(raw)
    names=('qca_cld3_kiwi_v2.ko','s23u_wonder_provider.ko','wonder.ko')
    with zipfile.ZipFile(a.zip) as z:
        for member in ('Image.gz','driver/manifest.json',*(f'driver/{n}' for n in names)):
            if len([x for x in z.infolist() if x.filename==member])!=1: raise ValueError(f'missing or duplicate {member}')
        image=gzip.decompress(z.read('Image.gz')); m=json.loads(z.read('driver/manifest.json'))
        if sha(raw)!=sha(image) or m.get('kernel_image_sha256')!=sha(image): raise ValueError('selected boot image does not match kernel ZIP and driver manifest')
        if set(m.get('modules',{}))!=set(names): raise ValueError('invalid driver manifest')
        payload={n:z.read(f'driver/{n}') for n in names}
        for n in names:
            if sha(payload[n])!=m['modules'][n]: raise ValueError(f'driver checksum mismatch: {n}')
    manifest=json.loads((a.base/'manifest.json').read_text()); old=manifest['modules']
    for n in names: manifest.setdefault('superseded_modules',{}).setdefault(n,[]).append(old[n])
    manifest['modules']=m['modules']
    dest=a.out/'vendor_dlkm/lib/modules'; dest.mkdir(parents=True)
    for n,data in payload.items(): (dest/n).write_bytes(data)
    (a.out/'manifest.json').write_text(json.dumps(manifest,indent=2)+'\n')
except (OSError,ValueError,KeyError,zipfile.BadZipFile,EOFError,struct.error) as e: p.exit(1,f'Wi-Fi driver ZIP validation failed: {e}\n')
