#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Execute getKey's patched smali control flow and check refresh ordering.

Usage: test_new_message_patch.py PATCHED_DECODE
This is a focused host-side check; ART and live view-id stability need device tests.
"""
from pathlib import Path
import re
import sys

base = Path(sys.argv[1]) / "smali_classes3/com/samsung/android/smartsuggestions/service"
handler = (base / "deepscreencapture/screenunderstanding/SmartReplyHandler.smali").read_text()
resolver = (base / "smartreply/SmartReplyResolver.smali").read_text()


def method(source, signature):
    start = source.index(signature)
    return source[start:source.index(".end method", start)]


key_method = method(handler, ".method private final getKey(")
lines = [line.strip() for line in key_method.splitlines()
         if line.strip() and not line.strip().startswith((".", "#"))]
labels = {line: index for index, line in enumerate(lines) if line.startswith(":")}


def key(text, sent, pkg, identity):
    registers = {"p1": {"getMessageText": text, "getSent": sent,
                        "getPackageName": pkg, "getAutofillId": identity}}
    result = None
    pc = 0
    for _ in range(160):
        line = lines[pc]
        pc += 1
        if line.startswith(":"):
            continue
        if line.startswith("invoke-"):
            args, target = re.match(r"invoke-\S+ \{([^}]*)\}, (.*)", line).groups()
            values = [registers.get(reg.strip()) for reg in args.split(",") if reg.strip()]
            name = target.split("->")[1].split("(")[0]
            if name.startswith("get"):
                result = values[0][name]
            elif name == "<init>":
                pass
            elif name == "append":
                value = values[1]
                values[0].append("null" if value is None else str(value).lower() if isinstance(value, bool) else str(value))
                result = values[0]
            elif name == "toString":
                result = "".join(values[0])
            elif name == "equals":
                result = values[0] == values[1]
            elif name == "isBlank":
                result = not values[0].strip()
            else:
                raise AssertionError(line)
        elif line.startswith("move-result"):
            registers[line.split()[1]] = result
        elif line.startswith("new-instance"):
            registers[line.split()[1].rstrip(",")] = []
        elif line.startswith("const-string"):
            reg, value = line.split(" ", 1)[1].split(", ", 1)
            registers[reg] = value.strip('"')
        elif line.startswith(("if-eqz", "if-nez")):
            op, reg, label = line.replace(",", "").split()
            truth = bool(registers[reg])
            if truth == (op == "if-nez"):
                pc = labels[label]
        elif line.startswith("return-object"):
            return registers[line.split()[1]]
        else:
            raise AssertionError(line)
    raise AssertionError("getKey did not terminate")


for pkg in ("com.whatsapp", "com.whatsapp.w4b"):
    first = key("same repeated text", False, pkg, "bubble-1")
    assert first == key("same repeated text", False, pkg, "bubble-1"), "recapture must deduplicate"
    assert first != key("same repeated text", False, pkg, "bubble-2"), "different bubble must be distinct"
    assert first != key("same repeated text", True, pkg, "bubble-1"), "sent/received remain distinct"
    assert first != key("changed text", False, pkg, "bubble-1"), "reused bubble with changed text"
    assert key("same repeated text", False, pkg, None) == "same repeated textfalse", "missing id fallback"
assert key("same", False, "other.app", "id1") == key("same", False, "other.app", "id2")
assert key("", False, "other.app", "id1") != key("", False, "other.app", "id2"), "blank stock identity"
handle = method(handler, ".method private final handleMessages(")
assert handle.index("->cacheMessages(") < handle.index("->refreshForNewMessages(") < handle.index("->replySentMap:")
assert re.search(r"move-result p0\s+if-eqz p0, :\w+\s+sget-object p0, .*->currentSessionId:", handle)
assert "->componentNameMap:" in handle and "->currentSessionId:" in handle
assert ".locals 1" in handle and ".locals 2" in key_method
refresh = method(resolver, ".method public final refreshForNewMessages(")
assert refresh.index("->cancel(") < refresh.index("->nowNudgeCache:") < refresh.index("->sendExitAction$")
assert '"com.whatsapp"' in refresh and '"com.whatsapp.w4b"' in refresh
assert "->suggestedRepliesCache:" in refresh and "->keyboardNudgeHistoryKeys:" in refresh
assert "->exit(" not in refresh and "InAppReplies" not in refresh, "avoid bridge exit-retention callback"
assert "monitor-enter" in refresh and ".catchall" in refresh, "preserve native cache locking"
print("Patched smali identity execution and accepted-active-session reset checks passed")
