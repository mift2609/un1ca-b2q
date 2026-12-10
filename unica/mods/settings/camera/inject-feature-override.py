#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 ssch71
#
# Make SamsungCamera's FeatureLoader read the UN1CA Settings override
# (/sdcard/Download/unica/unica_camera_feature.xml) before the stock
# /system/cameradata/camera-feature*.xml. The loader class is obfuscated and
# moves between camera builds, so it is located by its log strings and the
# hook is anchored on the File(path) -> exists() sequence instead of a diff.
#
# usage: inject-feature-override.py <decoded SamsungCamera.apk dir>
import os, re, sys

OVERRIDE = "/sdcard/Download/unica/unica_camera_feature.xml"
MARK = ":unica_cf_stock"

root = sys.argv[1]
cands = []
for d in sorted(os.listdir(root)):
    if not d.startswith("smali"):
        continue
    for dp, _, fs in os.walk(os.path.join(root, d)):
        for f in fs:
            if f.endswith(".smali"):
                p = os.path.join(dp, f)
                with open(p, encoding="utf-8") as fh:
                    s = fh.read()
                if '"loadFeature : start"' in s and '"/system/cameradata"' in s:
                    cands.append((p, s))
if len(cands) != 1:
    sys.exit(f"FeatureLoader not found uniquely ({len(cands)} candidates)")
path, src = cands[0]
if MARK in src:
    print(f"already patched: {os.path.relpath(path, root)}")
    sys.exit(0)

methods = list(re.finditer(r"^\.method .*?^\.end method\n", src, re.M | re.S))
hit = [m for m in methods if '"loadFeature : start"' in m.group(0)]
if len(hit) != 1:
    sys.exit("loadFeature method not found uniquely")
m = hit[0]
body = m.group(0)

loc = re.search(r"^    \.locals (\d+)$", body, re.M)
if not loc:
    sys.exit("method has no .locals directive")
n = int(loc.group(1))
if n + 1 > 15:
    sys.exit(f"no low registers left (.locals {n})")
r_file, r_tmp = f"v{n}", f"v{n + 1}"

seq = re.compile(
    r"(^    new-instance (v\d+), Ljava/io/File;\n(?:\n|^    \.line \d+\n)*"
    r"^    invoke-direct \{\2, (v\d+)\}, Ljava/io/File;-><init>\(Ljava/lang/String;\)V\n)"
    r"(?=(?:\n|^    \.line \d+\n)*^    invoke-virtual \{\2\}, Ljava/io/File;->exists\(\)Z$)",
    re.M)
start = body.find('"/system/cameradata"')
found = list(seq.finditer(body, start))
if len(found) != 1:
    sys.exit(f"File(path)->exists() anchor not found uniquely ({len(found)})")
a = found[0]
r_dst = a.group(2)

hook = f"""
    const-string {r_tmp}, "{OVERRIDE}"

    new-instance {r_file}, Ljava/io/File;

    invoke-direct {{{r_file}, {r_tmp}}}, Ljava/io/File;-><init>(Ljava/lang/String;)V

    invoke-virtual {{{r_file}}}, Ljava/io/File;->isFile()Z

    move-result {r_tmp}

    if-eqz {r_tmp}, {MARK}

    invoke-virtual {{{r_file}}}, Ljava/io/File;->canRead()Z

    move-result {r_tmp}

    if-eqz {r_tmp}, {MARK}

    move-object {r_dst}, {r_file}

    {MARK}
"""
body = body[:a.end()] + hook + body[a.end():]
body = body.replace(loc.group(0), f"    .locals {n + 2}", 1)
src = src[:m.start()] + body + src[m.end():]
with open(path, "w", encoding="utf-8") as fh:
    fh.write(src)
print(f"patched {os.path.relpath(path, root)} (.locals {n} -> {n + 2}, file reg {r_dst})")
