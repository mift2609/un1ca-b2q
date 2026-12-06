# SPDX-License-Identifier: GPL-3.0-or-later
# Device-local default; also accepts an exported environment override.
# Generation goes through the Rezoss AI provider (API or the built-in Samsung
# Language Core).
# Set the default to false to restore the previous ROM packaging.
if [[ "$TARGET_CODENAME" =~ ^(dm1q|dm2q|dm3q|b5q|q5q|x1q|y2q|z3q|c1q|c2q|r8q|gts7l|gts7lwifi)$ ]]; then
    UNICA_ENABLE_NATIVE_NOW_NUDGE="${UNICA_ENABLE_NATIVE_NOW_NUDGE:-true}"
else
    UNICA_ENABLE_NATIVE_NOW_NUDGE="${UNICA_ENABLE_NATIVE_NOW_NUDGE:-false}"
fi
# Local generation uses Samsung Language Core (see rezoss/languagecore); the
# Gemma and Qwen3 V73 local backends were removed.
export UNICA_LOCAL_LLM_BACKEND=languagecore
export UNICA_ENABLE_NATIVE_NOW_NUDGE
