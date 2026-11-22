package io.mesalabs.rezoss.ai;

import android.content.Context;
import android.provider.Settings;
import android.util.Log;

/** Aligns Samsung's signed action URLs and key ingress on the older PCC host. */
public final class LegacyActionUriRoute {
    private LegacyActionUriRoute() {}
    private static boolean enabled() throws Exception {
        if (android.os.Build.VERSION.class.getField("SEM_PLATFORM_INT").getInt(null) >= 180500) return false;
        Context context = (Context) Class.forName("android.app.ActivityThread")
                .getMethod("currentApplication").invoke(null);
        return context != null && Settings.Global.getInt(context.getContentResolver(),
                "rezoss_now_nudge_native", 0) == 1;
    }
    private static boolean isPcc() throws Exception {
        Class<?> config = Class.forName("com.samsung.android.app.deepsky.baseutil.process.ProcessConfig");
        Object companion = config.getField("Companion").get(null);
        return Boolean.TRUE.equals(companion.getClass().getMethod("isPcc").invoke(companion));
    }
    public static boolean useInline() {
        try {
            boolean active = enabled() && isPcc();
            if (active) Log.i("RezossActionUri", "legacy PCC signed-inline route");
            return active;
        } catch (Exception | LinkageError unavailable) { return false; }
    }
    public static boolean enableIngress() {
        try {
            if (!enabled() || isPcc()) return false;
            Object process = Class.forName("android.app.ActivityThread")
                    .getMethod("currentProcessName").invoke(null);
            boolean active = "com.samsung.android.smartsuggestions".equals(process);
            if (active) Log.i("RezossActionUri", "legacy main-process settings ingress enabled");
            return active;
        } catch (Exception | LinkageError unavailable) { return false; }
    }
}
