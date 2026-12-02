#!/usr/bin/env python3
# Copyright (c) 2026 Rezoss
# SPDX-License-Identifier: GPL-3.0-or-later
"""Extract bounded embedded SPIR-V candidates and disassemble with the local NDK.

Candidates end after the final contiguous OpFunction/OpFunctionEnd sequence.
The NDK validator decides whether each candidate is a valid module. This does
not establish which shader is active or identify runtime descriptor contents.
"""
import argparse
import hashlib
import json
from pathlib import Path
import struct
import subprocess


def extract(binary, output, disassembler, validator):
    source = binary.read_bytes()
    output.mkdir(parents=True, exist_ok=False)
    records = []
    position = 0
    while True:
        start = source.find(b'\x03\x02\x23\x07', position)
        if start < 0: break
        position = start + 4
        if start % 4 or start + 20 > len(source): continue
        _, version, generator, bound, schema = struct.unpack_from('<5I', source, start)
        if schema or not (0x10000 <= version <= 0x10600) or not (0 < bound < 100000): continue
        end = start + 20
        complete = False
        while end + 4 <= min(len(source), start + 1024 * 1024):
            instruction, = struct.unpack_from('<I', source, end)
            count, opcode = instruction >> 16, instruction & 0xffff
            if not count or end + count * 4 > len(source): break
            end += count * 4
            if opcode == 56:  # OpFunctionEnd
                if end + 4 <= len(source):
                    following, = struct.unpack_from('<I', source, end)
                    if following & 0xffff == 54: continue  # next OpFunction
                complete = True
                break
        if not complete: continue
        path = output / f'shader-{start:08x}.spv'
        path.write_bytes(source[start:end])
        valid = subprocess.run([str(validator), str(path)], capture_output=True, text=True)
        result = subprocess.run([str(disassembler), str(path), '-o', str(path.with_suffix('.spvasm'))],
                                capture_output=True, text=True)
        record = dict(offset=hex(start), bytes=end-start, bound=bound, version=hex(version),
                            validated=valid.returncode == 0, validator=valid.stderr,
                            disassembled=result.returncode == 0, diagnostic=result.stderr,
                            sha256=hashlib.sha256(source[start:end]).hexdigest())
        # The installed NDK predates SourceLanguage Slang=11. Preserve the raw
        # module and normalize ONLY OpSource's debug language to Unknown=0 in
        # a separately named analysis copy. Never package or execute that copy.
        if 'Invalid source language operand: 11' in valid.stderr:
            analysis = bytearray(source[start:end]); offset = 20; changes = []
            while offset < len(analysis):
                instruction, = struct.unpack_from('<I', analysis, offset)
                count, opcode = instruction >> 16, instruction & 0xffff
                if opcode == 3 and count >= 3 and struct.unpack_from('<I', analysis, offset+4)[0] == 11:
                    struct.pack_into('<I', analysis, offset+4, 0); changes.append(offset+4)
                offset += count * 4
            normalized = path.with_suffix('.analysis.spv'); normalized.write_bytes(analysis)
            checked = subprocess.run([str(validator), str(normalized)], capture_output=True, text=True)
            decoded = subprocess.run([str(disassembler), str(normalized), '-o', str(path.with_suffix('.analysis.spvasm'))],
                                     capture_output=True, text=True)
            record['analysisCopy'] = dict(debugLanguageChanges=changes, validated=checked.returncode == 0,
                                          validator=checked.stderr, disassembled=decoded.returncode == 0,
                                          diagnostic=decoded.stderr)
        records.append(record)
    ledger = dict(binary=str(binary.resolve()), sha256=hashlib.sha256(source).hexdigest(), candidates=records)
    (output / 'inventory.json').write_text(json.dumps(ledger, indent=2))
    print(json.dumps(ledger, indent=2))


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('binary', type=Path)
    parser.add_argument('output', type=Path)
    parser.add_argument('--disassembler', required=True, type=Path)
    parser.add_argument('--validator', required=True, type=Path)
    args = parser.parse_args()
    extract(args.binary, args.output, args.disassembler, args.validator)
