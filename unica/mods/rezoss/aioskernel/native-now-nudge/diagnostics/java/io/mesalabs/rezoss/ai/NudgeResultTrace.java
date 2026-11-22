package io.mesalabs.rezoss.ai;

import android.util.Log;
import java.util.List;

/** Diagnostic counts and flags only; never logs conversation or Gallery content. */
public final class NudgeResultTrace {
    private NudgeResultTrace() {}
    public static void defaultIme(boolean value) { Log.i("RezossNudgeResult", "default IME HoneyBoard=" + value); }
    public static void keyboard(boolean value) { Log.i("RezossNudgeResult", "PCC keyboard visible=" + value); }
    public static void photoResults(List<?> values) { Log.i("RezossNudgeResult", "photo URI results=" + (values == null ? -1 : values.size())); }
}
