// SPDX-License-Identifier: GPL-3.0-or-later
package io.mesalabs.unica.dashboard;

import android.content.Context;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.widget.ImageView;
import androidx.preference.PreferenceScreen;
import com.android.settingslib.core.lifecycle.LifecycleObserver;
import com.android.settingslib.core.lifecycle.events.OnStart;

/**
 * Four quick toggles that drive the existing toggle controllers, so their
 * side effects (reboot prompts, ViPER provider calls) stay exactly the same
 * as flipping the switch on the original page.
 */
public final class QuickTogglesController extends DashController implements LifecycleObserver, OnStart {
    private static final String TAG = "UnicaDashboard";
    private static final String[][] TOGGLES = {
        {"blur", "io.mesalabs.unica.settings.ui.LiveBlurPreferenceController", "unica_native_blur"},
        {"refresh", "io.mesalabs.unica.settings.ui.ForceMaxRefreshRatePreferenceController", "unica_max_refresh_rate"},
        {"viper", "io.mesalabs.unica.viper.ViperPreferenceController", "unica_viper_enabled"},
        {"games", "io.mesalabs.unica.settings.extra.GamesPropsPreferenceController", "unica_games_spoof"},
    };
    private static final Uri VIPER = Uri.parse("content://com.llsl.viper4android.unica");
    private final Object[] controllers = new Object[TOGGLES.length];
    private View root;

    public QuickTogglesController(Context context, String key) {
        super(context, key);
    }

    @Override public void displayPreference(PreferenceScreen screen) {
        super.displayPreference(screen);
        root = root(screen);
        for (int i = 0; i < TOGGLES.length; i++) {
            controllers[i] = create(TOGGLES[i][1], TOGGLES[i][2]);
            final int index = i;
            Dash.onClick(root, "unica_dash_t_" + TOGGLES[i][0], v -> toggle(index));
        }
        bind();
    }

    @Override public void onStart() {
        bind();
    }

    private Object create(String cls, String key) {
        try {
            return Class.forName(cls).getConstructor(Context.class, String.class).newInstance(context, key);
        } catch (Throwable missing) {
            return null;
        }
    }

    private boolean available(Object controller) {
        if (controller == null) return false;
        int status = -1;
        try {
            status = (Integer) controller.getClass().getMethod("getAvailabilityStatus").invoke(controller);
            if (status == 0 || status == 1) return true;
        } catch (Throwable failed) {
            Log.w(TAG, "Availability of " + controller.getClass().getSimpleName() + " failed", failed);
        }
        // ViperPreferenceController also requires its driver file to be visible
        // from the Settings process; the tile only needs the control provider.
        if (controller.getClass().getName().equals(TOGGLES[2][1]) && viperReachable()) return true;
        Log.i(TAG, controller.getClass().getSimpleName() + " unavailable, status " + status);
        return false;
    }

    private boolean viperReachable() {
        try {
            Bundle result = context.getContentResolver().call(VIPER, "get", null, null);
            return result != null && result.containsKey("enabled");
        } catch (Throwable unavailable) {
            Log.i(TAG, "ViPER control provider unreachable: " + unavailable);
            return false;
        }
    }

    private static boolean checked(Object controller) {
        try {
            return (Boolean) controller.getClass().getMethod("isChecked").invoke(controller);
        } catch (Throwable failed) {
            return false;
        }
    }

    private void toggle(int index) {
        Object controller = controllers[index];
        if (!available(controller)) return;
        try {
            controller.getClass().getMethod("setChecked", boolean.class).invoke(controller, !checked(controller));
        } catch (Throwable failed) {
            Log.w(TAG, "Quick toggle " + TOGGLES[index][0] + " failed", failed);
        }
        bind();
    }

    private void bind() {
        if (root == null) return;
        for (int i = 0; i < TOGGLES.length; i++) {
            String name = "unica_dash_t_" + TOGGLES[i][0];
            View tile = Dash.view(root, name);
            if (tile == null) continue;
            boolean available = available(controllers[i]);
            boolean on = available && checked(controllers[i]);
            Dash.background(tile, context, on ? "unica_dash_bg_toggle_on" : "unica_dash_bg_toggle_off");
            View icon = Dash.view(root, name + "_icon");
            if (icon instanceof ImageView) Dash.background(icon, context, on ? "unica_dash_circle_on" : "unica_dash_circle_off");
            Dash.text(root, name + "_state", !available ? Dash.str(context, "unica_dash_unavailable", "Unavailable")
                    : on ? Dash.str(context, "unica_dash_on", "On") : Dash.str(context, "unica_dash_off", "Off"));
            tile.setEnabled(available);
            tile.setAlpha(available ? 1f : 0.5f);
        }
    }
}
