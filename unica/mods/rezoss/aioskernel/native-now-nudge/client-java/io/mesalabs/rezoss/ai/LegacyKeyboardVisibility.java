package io.mesalabs.rezoss.ai;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;

/** Restores keyboard state for Now Nudge on a pre-9.5 PCC framework. */
public final class LegacyKeyboardVisibility {
    private static final String TAG = "RezossKeyboardState";
    private static final String ACTION = "ResponseAxT9Info";
    private static Context registeredContext;
    private static BroadcastReceiver receiver;
    private LegacyKeyboardVisibility() {}

    private static boolean enabled(Context context) throws Exception {
        if (context == null || android.os.Build.VERSION.class.getField("SEM_PLATFORM_INT").getInt(null) >= 180500)
            return false;
        Class<?> config = Class.forName("com.samsung.android.app.deepsky.baseutil.process.ProcessConfig");
        Object companion = config.getField("Companion").get(null);
        return Boolean.TRUE.equals(companion.getClass().getMethod("isPcc").invoke(companion))
                && Settings.Global.getInt(context.getContentResolver(), "rezoss_now_nudge_native", 0) == 1;
    }

    /** Null retains the stock cache path when this compatibility route is unavailable. */
    public static Boolean isShown(Context context) {
        try {
            if (!enabled(context)) return null;
            Object manager = context.getSystemService(Context.INPUT_METHOD_SERVICE);
            if (manager == null) return null;
            Object state = manager.getClass().getMethod("semIsInputMethodShown").invoke(manager);
            if (!(state instanceof Boolean)) return null;
            Log.i(TAG, "framework keyboard visible=" + state);
            return (Boolean) state;
        } catch (Exception | LinkageError failure) {
            Log.i(TAG, "framework keyboard state unavailable");
            return null;
        }
    }

    private static void publish(Context context) {
        Boolean shown = isShown(context);
        if (shown == null) return;
        try {
            String ime = Settings.Secure.getString(context.getContentResolver(), "default_input_method");
            boolean honeyboard = "com.samsung.android.honeyboard/.service.HoneyBoardService".equals(ime)
                    || "com.samsung.android.honeyboard/com.samsung.android.writingtoolkit.service.FakeHoneyBoardService".equals(ime);
            Bundle values = new Bundle();
            values.putBoolean("keyboard_visible", honeyboard && shown);
            values.putBoolean("keyboard_visibility_event", true);
            Class<?> holder = Class.forName("com.samsung.android.smartsuggestions.pcc.PccSettingDataHolder");
            Object instance = holder.getField("INSTANCE").get(null);
            holder.getMethod("update", Bundle.class).invoke(instance, values);
        } catch (Exception | LinkageError failure) {
            Log.i(TAG, "keyboard listener update unavailable");
        }
    }

    public static synchronized void register(Context context) {
        try {
            if (!enabled(context) || receiver != null) return;
            Context app = context.getApplicationContext();
            BroadcastReceiver candidate = new BroadcastReceiver() {
                @Override public void onReceive(Context context, Intent intent) {
                    // Treat the legacy broadcast only as a wake-up. Never trust its extras.
                    if (intent != null && ACTION.equals(intent.getAction())) publish(context);
                }
            };
            app.registerReceiver(candidate, new IntentFilter(ACTION),
                    "android.permission.WRITE_SECURE_SETTINGS", new Handler(Looper.getMainLooper()), Context.RECEIVER_EXPORTED);
            registeredContext = app;
            receiver = candidate;
            Log.i(TAG, "legacy keyboard observer registered");
        } catch (Exception | LinkageError failure) {
            Log.i(TAG, "legacy keyboard observer unavailable");
        }
    }

    public static synchronized void unregister(Context context) {
        if (receiver == null) return;
        try { registeredContext.unregisterReceiver(receiver); }
        catch (IllegalArgumentException ignored) { }
        finally { receiver = null; registeredContext = null; }
    }
}
