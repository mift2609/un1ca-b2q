#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Generate a WhatsApp message-identity and accepted-arrival refresh patch.

Reads a cumulative SmartSuggestions decode; never edits extracted smali.
"""
import difflib
from pathlib import Path
import re
import sys

decoded, output = map(Path, sys.argv[1:])
if output.exists():
    raise SystemExit("Refusing to overwrite existing patch")
prefix = "smali_classes3/com/samsung/android/smartsuggestions/service/"
handler = prefix + "deepscreencapture/screenunderstanding/SmartReplyHandler.smali"
resolver = prefix + "smartreply/SmartReplyResolver.smali"
H = "Lcom/samsung/android/smartsuggestions/service/deepscreencapture/screenunderstanding/SmartReplyHandler;"
M = "Lcom/samsung/android/smartsuggestions/service/deepscreencapture/screenunderstanding/ConversationMessage;"
R = "Lcom/samsung/android/smartsuggestions/service/smartreply/SmartReplyResolver;"
parts = ["Subject: [PATCH] Distinguish repeated WhatsApp bubbles and refresh accepted context\n\n",
         "After cumulative native patches. Preserve Samsung new-message geometry and gates.\n",
         "WhatsApp only; missing identity falls back to original key.\n\n"]


def emit(relative, before, after):
    assert before != after, relative
    for line in difflib.unified_diff(before.splitlines(True), after.splitlines(True),
                                     fromfile="a/" + relative, tofile="b/" + relative):
        parts.append("\n" if line == " \n" else line)


before = (decoded / handler).read_text()
after = before
start = after.index(".method private final getKey(")
end = after.index(".end method", start)
method = after[start:end]
assert ".locals 2" in method
marker = re.search(r"    if-eqz v0, (:\w+)\n\n(?=    invoke-virtual \{p1\}, .*->getAutofillId)", method)
assert marker
done = marker[1]
replacement = f'''    if-nez v0, :rezoss_include_bubble_identity

    invoke-virtual {{p1}}, {M}->getPackageName()Ljava/lang/String;

    move-result-object v0

    const-string v1, "com.whatsapp"

    invoke-virtual {{v1, v0}}, Ljava/lang/String;->equals(Ljava/lang/Object;)Z

    move-result v1

    if-nez v1, :rezoss_check_bubble_identity

    const-string v1, "com.whatsapp.w4b"

    invoke-virtual {{v1, v0}}, Ljava/lang/String;->equals(Ljava/lang/Object;)Z

    move-result v0

    if-eqz v0, {done}

    :rezoss_check_bubble_identity
    invoke-virtual {{p1}}, {M}->getAutofillId()Landroid/view/autofill/AutofillId;

    move-result-object v0

    if-eqz v0, {done}

    :rezoss_include_bubble_identity
'''
method = method[:marker.start()] + replacement + method[marker.end():]
after = after[:start] + method + after[end:]

start = after.index(".method private final handleMessages(")
end = after.index(".end method", start)
method = after[start:end]
assert ".locals 1" in method
marker = re.search(r"(    if-eqz p0, :\w+\n\n)(?=    sget-object p0, .*->replySentMap)", method)
assert marker
refresh = f'''    sget-object p0, {H}->currentSessionId:Landroid/view/contentcapture/ContentCaptureSessionId;

    invoke-static {{p0, p3}}, Lkotlin/jvm/internal/h;->l(Ljava/lang/Object;Ljava/lang/Object;)Z

    move-result p0

    if-eqz p0, :rezoss_refresh_finished

    sget-object p0, {H}->componentNameMap:Ljava/util/HashMap;

    invoke-virtual {{p0, p3}}, Ljava/util/HashMap;->get(Ljava/lang/Object;)Ljava/lang/Object;

    move-result-object p0

    check-cast p0, Landroid/content/ComponentName;

    if-eqz p0, :rezoss_refresh_finished

    invoke-virtual {{p0}}, Landroid/content/ComponentName;->getPackageName()Ljava/lang/String;

    move-result-object v0

    sget-object p0, {R}->INSTANCE:{R}

    invoke-virtual {{p0, p1, p3, v0}}, {R}->refreshForNewMessages(Landroid/content/Context;Landroid/view/contentcapture/ContentCaptureSessionId;Ljava/lang/String;)V

    :rezoss_refresh_finished
'''
method = method[:marker.end()] + refresh + method[marker.end():]
after = after[:start] + method + after[end:]
emit(handler, before, after)

before = (decoded / resolver).read_text()
assert "refreshForNewMessages(" not in before
exit_start = before.index(".method public final exit(")
exit_end = before.index(".end method", exit_start)
native_reset_start = before.index('    const-string p2, "SmartReplyResolver[reply]"\n\n    monitor-enter p2', exit_start, exit_end)
native_reset = before[native_reset_start:exit_end]
assert "->InAppReplies" not in native_reset
assert all(name in native_reset for name in ("->nowNudgeCache:", "->suggestedRepliesCache:", "->keyboardNudgeHistoryKeys:", "->sendExitAction$"))
native_reset = native_reset.replace("    return-void", '''    const-string v0, "RezossMessageRefresh"

    const-string v1, "accepted_new_context old_job_cancelled native_reset"

    invoke-static {v0, v1}, Landroid/util/Log;->i(Ljava/lang/String;Ljava/lang/String;)I

    :rezoss_refresh_done
    return-void''', 1)
method = f'''
.method public final refreshForNewMessages(Landroid/content/Context;Landroid/view/contentcapture/ContentCaptureSessionId;Ljava/lang/String;)V
    .locals 2

    const-string v0, "com.whatsapp"

    invoke-virtual {{v0, p3}}, Ljava/lang/String;->equals(Ljava/lang/Object;)Z

    move-result v0

    if-nez v0, :rezoss_refresh_whatsapp

    const-string v0, "com.whatsapp.w4b"

    invoke-virtual {{v0, p3}}, Ljava/lang/String;->equals(Ljava/lang/Object;)Z

    move-result v0

    if-eqz v0, :rezoss_refresh_done

    :rezoss_refresh_whatsapp
    sget-object v0, {R}->jobMap:Ljava/util/Map;

    invoke-interface {{v0, p2}}, Ljava/util/Map;->get(Ljava/lang/Object;)Ljava/lang/Object;

    move-result-object v0

    check-cast v0, Lkotlinx/coroutines/Job;

    if-eqz v0, :rezoss_refresh_reset

    const/4 v1, 0x0

    invoke-interface {{v0, v1}}, Lkotlinx/coroutines/Job;->cancel(Ljava/util/concurrent/CancellationException;)V

    :rezoss_refresh_reset
    const/4 v0, 0x0

{native_reset}
.end method
'''
after = before.rstrip() + "\n" + method
emit(resolver, before, after)
output.write_text("".join(parts))
