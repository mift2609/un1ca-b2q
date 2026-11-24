#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Correct native lifecycle handling after 0005/0007; observe completed replies.

Input must exclude the disabled 0008 native-pinning experiment.
"""
import difflib
from pathlib import Path
import sys

decoded, compiled, output = map(Path, sys.argv[1:])
if output.exists():
    raise SystemExit("Refusing to overwrite an existing patch")
parts = ["Subject: [PATCH] Preserve Samsung reply lifecycle and trace completed dismissal\n\n"]


def diff(relative, after):
    path = decoded / relative
    before = path.read_text() if path.exists() else ""
    assert before != after, relative
    for line in difflib.unified_diff(before.splitlines(True), after.splitlines(True),
                                     fromfile="a/" + relative if path.exists() else "/dev/null",
                                     tofile="b/" + relative):
        if line == " \n":
            line = "\n"
        parts.append(line)


receiver = "smali_classes2/com/samsung/android/honeyboard/base/suggestedreplies/receiver/SuggestedRepliesReceiver.smali"
source = (decoded / receiver).read_text()
assert "acceptedNative" not in source, "Exclude old 0008 experiment"
marker = "    invoke-interface {p0, v1}, Ljk/c;->L1(Lkk/b;)V"
assert source.count(marker) == 1
# Receiver has already trimmed, converted and rejected empty reply data here.
anchor = source.rindex("    invoke-virtual {p0}", 0, source.index(marker))
source = source[:anchor] + "    invoke-static {v1}, Lio/mesalabs/rezoss/ai/KeyboardReplyRetention;->acceptedCompleted(Ljava/lang/Object;)V\n\n" + source[anchor:]
diff(receiver, source)

controller = "smali_classes2/jk/t.smali"
source = (decoded / controller).read_text()
marker = "    invoke-interface {p0, p1, p2}, Ljk/o;->show(Lkk/b;Z)V"
assert source.count(marker) == 1
source = source.replace(marker, marker + "\n\n    invoke-static {p1}, Lio/mesalabs/rezoss/ai/NativeReplyDismissalTrace;->shown(Ljava/lang/Object;)V")
diff(controller, source)

for path in sorted(compiled.rglob("*.smali")):
    if path.stem not in ("KeyboardReplyRetention", "NativeReplyDismissalTrace"):
        continue
    relative = "smali_classes5/" + path.relative_to(compiled).as_posix()
    diff(relative, path.read_text())
output.write_text("".join(parts))
