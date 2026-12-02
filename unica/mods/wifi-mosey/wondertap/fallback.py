#!/usr/bin/env python3
# Copyright (c) 2026 Rezoss
# SPDX-License-Identifier: GPL-3.0-or-later
"""Split the validated Wondertap stage into a self-contained mosey/ module dir.

The stock S23U WLAN driver stays in /vendor_dlkm/lib/modules with untouched
loader metadata. The Mosey stack goes to /vendor_dlkm/lib/modules/mosey with
its own modules.dep, so vendor_modprobe.sh can try it first and fall back to
the stock driver when it does not load (custom kernel with other symbol CRCs).
"""
import argparse
from pathlib import Path
import shutil
import sys

MODULES = ("s23u_wonder_provider.ko", "qca_cld3_kiwi_v2.ko", "wonder.ko")
MAIN = "/vendor/lib/modules/"
MOSEY = MAIN + "mosey/"


def split(stage, out):
    src = stage / "vendor_dlkm/lib/modules"
    dst = out / "vendor_dlkm/lib/modules/mosey"
    rows = {}
    for line in (src / "modules.dep").read_text().splitlines():
        key, sep, value = line.partition(":")
        if sep:
            rows[key] = value.split()
    ours = {MAIN + name for name in MODULES}
    missing = ours - rows.keys()
    if missing:
        raise SystemExit("Staged modules.dep lacks: " + " ".join(sorted(missing)))

    def relocate(path):
        return MOSEY + Path(path).name if path in ours else path

    # libmodprobe resolves every dependency through this directory's own
    # modules.dep, so emit the full closure. Stock rows keep their main-dir
    # paths; already-loaded ones return EEXIST, which libmodprobe accepts.
    closure = []

    def walk(key):
        if key in closure:
            return
        if key not in rows:
            raise SystemExit("Staged modules.dep lacks dependency row: " + key)
        for dependency in rows[key]:
            walk(dependency)
        closure.append(key)

    for name in MODULES:
        walk(MAIN + name)
    dep = "".join(
        relocate(key) + ":" + "".join(" " + relocate(d) for d in rows[key]) + "\n"
        for key in closure)
    stems = {Path(name).stem for name in MODULES}
    meta = {"modules.dep": dep, "modules.load": "\n".join(MODULES) + "\n"}
    for filename, owner_index in (("modules.alias", -1), ("modules.softdep", 1)):
        kept = []
        for line in (src / filename).read_text().splitlines():
            words = line.split()
            if len(words) > 1 and words[owner_index] in stems:
                kept.append(line)
        meta[filename] = "".join(line + "\n" for line in kept)
    dst.mkdir(parents=True, exist_ok=True)
    for name in MODULES:
        shutil.copy2(src / name, dst / name)
    for name, content in meta.items():
        (dst / name).write_text(content)
    print("Mosey WLAN stack staged in vendor_dlkm/lib/modules/mosey (stock driver kept as fallback)")


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("--stage", type=Path, required=True, help="prepare.py --stage output")
    p.add_argument("--out", type=Path, required=True)
    args = p.parse_args()
    try:
        split(args.stage, args.out)
    except OSError as error:
        sys.exit("Mosey fallback staging failed: %s" % error)


if __name__ == "__main__":
    main()
