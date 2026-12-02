// SPDX-License-Identifier: GPL-3.0-or-later
package io.mesalabs.unica.dashboard;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.view.View;
import androidx.preference.Preference;
import androidx.preference.PreferenceScreen;
import com.android.settingslib.core.lifecycle.LifecycleObserver;
import com.android.settingslib.core.lifecycle.events.OnStart;
import com.android.settingslib.core.lifecycle.events.OnStop;

/** Shown after a "restart required" prompt was dismissed, until the next boot. */
public final class RestartBannerController extends DashController
        implements LifecycleObserver, OnStart, OnStop, SharedPreferences.OnSharedPreferenceChangeListener {
    private final Handler main = new Handler(Looper.getMainLooper());
    private Preference preference;

    public RestartBannerController(Context context, String key) {
        super(context, key);
    }

    /* Settings re-applies visibility from isAvailable() (displayPreference and
     * DashboardFragment.updatePreferenceVisibility), so the banner must be
     * CONDITIONALLY_UNAVAILABLE when no restart is pending, not just hidden. */
    @Override public int getAvailabilityStatus() {
        return Dash.restartPending(context) ? 0 : 2;
    }

    @Override public void displayPreference(PreferenceScreen screen) {
        super.displayPreference(screen);
        preference = screen.findPreference(getPreferenceKey());
        View root = root(screen);
        Dash.onClick(root, "unica_dash_restart_later", v -> {
            Dash.clearRestart(context);
            update();
        });
        Dash.onClick(root, "unica_dash_restart_now", v -> {
            try {
                context.getSystemService(PowerManager.class).reboot(null);
            } catch (Throwable denied) {
            }
        });
        update();
    }

    @Override public void onStart() {
        Dash.prefs(context).registerOnSharedPreferenceChangeListener(this);
        update();
    }

    @Override public void onStop() {
        Dash.prefs(context).unregisterOnSharedPreferenceChangeListener(this);
    }

    @Override public void onSharedPreferenceChanged(SharedPreferences prefs, String key) {
        if ("restart_boot".equals(key)) main.post(this::update);
    }

    private void update() {
        if (preference != null) preference.setVisible(Dash.restartPending(context));
    }
}
