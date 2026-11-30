#!/usr/bin/env python3
# Copyright (c) 2026 Rezoss
# SPDX-License-Identifier: GPL-3.0-or-later
"""Write the M3E kit smali as a new-file SecSettings patch (backs up a changed patch)."""
from pathlib import Path
import datetime
import shutil
import sys

root = Path(__file__).resolve().parent.parent
output = root / 'smali/system/priv-app/SecSettings/SecSettings.apk/0020-Add-M3-Expressive-UI-kit.patch'
parts = ['From 0000000000000000000000000000000000000000 Mon Sep 17 00:00:00 2001\n'
         'From: UN1CA <unica@local>\n'
         'Subject: [PATCH] Add M3 Expressive UI kit\n\n'
         'Generated from settings/m3e/java.\n\n']
count = 0
for p in sorted(Path(sys.argv[1]).rglob('*.smali')):
    rel = p.relative_to(sys.argv[1]).as_posix()
    if not rel.startswith('io/mesalabs/unica/m3e/'):
        continue
    path = 'smali_classes4/' + rel
    lines = p.read_text().splitlines(keepends=True)
    parts.append(f'diff --git a/{path} b/{path}\nnew file mode 100644\n--- /dev/null\n+++ b/{path}\n'
                 f'@@ -0,0 +1,{len(lines)} @@\n')
    parts.extend('+' + line for line in lines)
    parts.append('\n')
    count += 1
if count == 0:
    raise SystemExit('No M3E smali found')
content = ''.join(parts)
if output.exists() and output.read_text() != content:
    shutil.copy2(output, f'{output}.bak.{datetime.datetime.now():%Y%m%d_%H%M%S}')
output.write_text(content)
print(f'{output} ({count} classes)')
