// SPDX-License-Identifier: GPL-3.0-or-later
package io.mesalabs.unica.dashboard;

import android.content.Context;
import android.view.View;
import androidx.preference.PreferenceScreen;
import com.android.settingslib.core.lifecycle.LifecycleObserver;
import com.android.settingslib.core.lifecycle.events.OnStart;

/** Integrity page: active PIF profile in green, or "No profile" in red. */
public final class PifProfileController extends DashController implements LifecycleObserver, OnStart {
    private View root;

    public PifProfileController(Context context, String key) {
        super(context, key);
    }

    @Override public void displayPreference(PreferenceScreen screen) {
        super.displayPreference(screen);
        root = root(screen);
        bind();
    }

    @Override public void onStart() {
        bind();
    }

    private void bind() {
        if (root == null) return;
        String[] state = Status.pif(context, true);
        Dash.text(root, "unica_dash_pf_value", state[0], state[2]);
        Dash.text(root, "unica_dash_pf_note", state[1]);
        Dash.badge(root, "unica_dash_pf", state[2]);
    }
}
