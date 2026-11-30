// SPDX-License-Identifier: GPL-3.0-or-later
package io.mesalabs.unica.dashboard;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;
import android.view.View;
import android.widget.ImageView;
import androidx.preference.PreferenceScreen;
import com.android.settingslib.core.lifecycle.LifecycleObserver;
import com.android.settingslib.core.lifecycle.events.OnStart;
import com.android.settingslib.core.lifecycle.events.OnStop;

/** UN1CA hub status card: ROM header plus PIF, Keybox, OTA and Modules tiles. */
public final class StatusCardController extends DashController
        implements LifecycleObserver, OnStart, OnStop, SharedPreferences.OnSharedPreferenceChangeListener {
    private static final String TAG = "UnicaDashboard";
    private static final long STALE = 24L * 60 * 60 * 1000;
    private final Handler main = new Handler(Looper.getMainLooper());
    private View root;

    public StatusCardController(Context context, String key) {
        super(context, key);
    }

    @Override public void displayPreference(PreferenceScreen screen) {
        super.displayPreference(screen);
        root = root(screen);
        wire();
        bind();
        DashboardJob.schedule(context);
        long checked = Dash.prefs(context).getLong("ota_checked", 0);
        if (System.currentTimeMillis() - checked > STALE && !Checks.otaChecking) Checks.runAsync(context, true, true);
        else Checks.keyboxIfUnchecked(context);
    }

    @Override public void onStart() {
        Dash.prefs(context).registerOnSharedPreferenceChangeListener(this);
        Checks.keyboxIfUnchecked(context); // e.g. back from picking a keybox in the TEE Simulator
        bind();
    }

    @Override public void onStop() {
        Dash.prefs(context).unregisterOnSharedPreferenceChangeListener(this);
    }

    @Override public void onSharedPreferenceChanged(SharedPreferences prefs, String key) {
        main.post(this::bind);
    }

    private void wire() {
        if (root == null) return;
        Dash.onClick(root, "unica_dash_tile_pif", v -> Dash.open(context, Dash.SETTINGS, "io.mesalabs.unica.pif.PifActivity"));
        Dash.onClick(root, "unica_dash_tile_keybox", v -> Dash.openKeybox(context));
        Dash.onClick(root, "unica_dash_tile_ota", v -> Dash.open(context, Dash.SETTINGS, "io.mesalabs.unica.ota.OtaActivity"));
        Dash.onClick(root, "unica_dash_download", v -> Dash.open(context, Dash.SETTINGS, "io.mesalabs.unica.ota.OtaActivity"));
        Dash.onClick(root, "unica_dash_tile_modules", v -> Dash.open(context, Dash.SETTINGS,
                "io.mesalabs.unica.troubleshooting.TroubleshootingActivity"));
        Dash.onClick(root, "unica_dash_kb_refresh", v -> {
            if (Checks.keyboxChecking) return;
            Checks.runAsync(context, false, true);
            bind();
        });
        Dash.onClick(root, "unica_dash_ota_refresh", v -> {
            if (Checks.otaChecking) return;
            Checks.runAsync(context, true, true);
            bind();
        });
    }

    private void bind() {
        if (root == null) return;
        try {
            Dash.text(root, "unica_dash_hero_label", "UN1CA · " + oneUi());
            Dash.text(root, "unica_dash_rom", Dash.prop("ro.unica.version", Build.DISPLAY));
            Dash.text(root, "unica_dash_device", deviceName() + " · " + Build.DEVICE);
            tile("pif", Status.pif(context, false));
            String[] keybox = Status.keybox(context, false);
            tile("kb", keybox);
            tile("ota", Status.ota(context));
            tile("mod", Status.modules(context));
            View download = Dash.view(root, "unica_dash_download");
            if (download != null) download.setVisibility(Status.otaAvailable(context) ? View.VISIBLE : View.GONE);
        } catch (Throwable failed) {
            Log.w(TAG, "Status card update failed", failed);
        }
    }

    private void tile(String name, String[] state) {
        Dash.text(root, "unica_dash_" + name + "_value", state[0], state[2]);
        Dash.text(root, "unica_dash_" + name + "_note", state[1]);
        // State icon next to the value, so the verdict is not colour-only.
        View icon = Dash.view(root, "unica_dash_" + name + "_icon");
        if (icon instanceof ImageView) {
            String glyph = Status.OK.equals(state[2]) ? "check" : Status.BAD.equals(state[2]) ? "alert"
                    : Status.INFO.equals(state[2]) ? "download" : "dash";
            int id = Dash.res(context, "drawable", "ic_unica_m3_" + glyph);
            if (id != 0) ((ImageView) icon).setImageResource(id);
            ((ImageView) icon).setImageTintList(ColorStateList.valueOf(Dash.color(context, state[2], 0xFF808080)));
        }
    }

    private static String oneUi() {
        try {
            int version = Integer.parseInt(Dash.prop("ro.build.version.oneui", "0"));
            if (version > 0) return "ONE UI " + version / 10000 + "." + (version / 100) % 100;
        } catch (NumberFormatException ignored) {
        }
        return "ONE UI";
    }

    private String deviceName() {
        try {
            String name = Settings.Global.getString(context.getContentResolver(), "device_name");
            if (name != null && !name.isEmpty()) return name;
        } catch (Throwable ignored) {
        }
        return Build.MODEL;
    }
}
