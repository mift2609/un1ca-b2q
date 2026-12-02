// SPDX-License-Identifier: GPL-3.0-or-later
package io.mesalabs.unica.dashboard;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import androidx.preference.PreferenceScreen;
import com.android.settingslib.core.lifecycle.LifecycleObserver;
import com.android.settingslib.core.lifecycle.events.OnStart;
import com.android.settingslib.core.lifecycle.events.OnStop;

/** Integrity page: active keybox file, revocation colour and quick actions. */
public final class KeyboxCardController extends DashController
        implements LifecycleObserver, OnStart, OnStop, SharedPreferences.OnSharedPreferenceChangeListener {
    private final Handler main = new Handler(Looper.getMainLooper());
    private View root;

    public KeyboxCardController(Context context, String key) {
        super(context, key);
    }

    @Override public void displayPreference(PreferenceScreen screen) {
        super.displayPreference(screen);
        root = root(screen);
        Dash.onClick(root, "unica_dash_kb_change", v -> Dash.openKeybox(context));
        Dash.onClick(root, "unica_dash_kb_check", v -> {
            if (Checks.keyboxChecking) return;
            Checks.runAsync(context, false, true);
            bind();
        });
        bind();
    }

    @Override public void onStart() {
        Dash.prefs(context).registerOnSharedPreferenceChangeListener(this);
        Checks.keyboxIfUnchecked(context);
        bind();
    }

    @Override public void onStop() {
        Dash.prefs(context).unregisterOnSharedPreferenceChangeListener(this);
    }

    @Override public void onSharedPreferenceChanged(SharedPreferences prefs, String key) {
        main.post(this::bind);
    }

    private void bind() {
        if (root == null) return;
        String[] state = Status.keybox(context, true);
        Dash.text(root, "unica_dash_kb_name", state[0], state[2]);
        Dash.text(root, "unica_dash_kb_long", state[1]);
        Dash.badge(root, "unica_dash_kb", state[2]);
    }
}
