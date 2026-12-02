// SPDX-License-Identifier: GPL-3.0-or-later
package io.mesalabs.unica.dashboard;

import android.app.AlertDialog;
import android.content.Context;
import android.net.Uri;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.Log;
import android.view.View;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.Toast;
import androidx.preference.PreferenceScreen;
import com.android.settingslib.core.lifecycle.LifecycleObserver;
import com.android.settingslib.core.lifecycle.events.OnStart;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Up to four user-chosen quick toggles. Each drives the existing toggle
 * controller of its settings row, so side effects (reboot prompts, provider
 * calls) stay exactly the same as flipping the switch on the original page.
 * Edit opens a picker; a long press replaces one tile.
 */
public final class QuickTogglesController extends DashController implements LifecycleObserver, OnStart {
    private static final String TAG = "UnicaDashboard";
    private static final String PREF = "quick_toggles";
    private static final String DEFAULT = "blur,refresh,viper,games";
    private static final int SLOTS = 4;
    private static final Uri VIPER = Uri.parse("content://com.llsl.viper4android.unica");

    /*
     * {id, controller, preference key, label string, icon}. Only controllers whose
     * isChecked/setChecked work without their own row being displayed are listed.
     * Left out on purpose: Relax SDHMS (needs its page to load state first), Adcert,
     * PIF/Keybox (cast their row), speaker profile, and the "Use with care" switches.
     */
    private static final String[][] CATALOG = {
        {"blur", "io.mesalabs.unica.settings.ui.LiveBlurPreferenceController", "unica_native_blur", "unica_dash_toggle_blur", "ic_unica_dash_blur"},
        {"refresh", "io.mesalabs.unica.settings.ui.ForceMaxRefreshRatePreferenceController", "unica_max_refresh_rate", "unica_dash_toggle_refresh", "ic_unica_dash_hz"},
        {"viper", "io.mesalabs.unica.viper.ViperPreferenceController", "unica_viper_enabled", "unica_dash_toggle_viper", "ic_unica_dash_viper"},
        {"games", "io.mesalabs.unica.settings.extra.GamesPropsPreferenceController", "unica_games_spoof", "unica_dash_toggle_games", "ic_unica_dash_games"},
        {"vulkan", "io.mesalabs.unica.settings.ui.VulkanPreferenceController", "unica_vulkan", "unica_dash_toggle_vulkan", "ic_unica_dash_gpu"},
        {"boot_sound", "io.mesalabs.unica.settings.ui.BootSoundPreferenceController", "unica_boot_sound", "unica_dash_toggle_boot_sound", "ic_unica_dash_power"},
        {"portrom", "io.mesalabs.unica.portrom.PortRomAudioPreferenceController", "unica_portrom_audio", "unica_dash_toggle_portrom", "ic_unica_dash_music"},
        {"secure_ss", "io.mesalabs.unica.settings.wm.SecureScreenshotPreferenceController", "unica_secure_ss", "unica_dash_toggle_secure_ss", "ic_unica_dash_lock"},
        {"ss_detection", "io.mesalabs.unica.settings.wm.CaptureDetectionPreferenceController", "unica_ss_detection", "unica_dash_toggle_ss_detection", "ic_unica_dash_eye"},
        {"mock_location", "io.mesalabs.unica.settings.extra.MockLocationPreferenceController", "unica_mock_location", "unica_dash_toggle_mock_location", "ic_unica_dash_location"},
        {"store_spoof", "io.mesalabs.unica.settings.extra.GalaxyStoreSpoofPreferenceController", "unica_galaxy_store_spoof", "unica_dash_toggle_store_spoof", "ic_unica_dash_store"},
        {"gphotos", "io.mesalabs.unica.settings.extra.GooglePhotosPreferenceController", "unica_gphotos", "unica_dash_toggle_gphotos", "ic_unica_dash_photo"},
        {"now_nudge", "io.mesalabs.unica.settings.extra.NowNudgeExperimentalPreferenceController", "unica_now_nudge_experimental", "unica_dash_toggle_now_nudge", "ic_unica_dash_spark"},
    };

    private final Map<String, Object> controllers = new HashMap<>();
    private final List<String> chosen = new ArrayList<>();
    private View root;

    public QuickTogglesController(Context context, String key) {
        super(context, key);
    }

    @Override public void displayPreference(PreferenceScreen screen) {
        super.displayPreference(screen);
        root = root(screen);
        for (int i = 0; i < SLOTS; i++) {
            final int slot = i;
            View tile = Dash.view(root, "unica_dash_t" + i);
            if (tile == null) continue;
            tile.setOnClickListener(v -> toggle(slot));
            tile.setOnLongClickListener(v -> {
                replace(slot);
                return true;
            });
        }
        Dash.onClick(root, "unica_dash_t_edit", v -> edit());
        load();
        bind();
    }

    @Override public void onStart() {
        bind();
    }

    /* ---------- selection ---------- */

    private static String[] entry(String id) {
        for (String[] item : CATALOG) if (item[0].equals(id)) return item;
        return null;
    }

    private void load() {
        chosen.clear();
        String raw = Dash.prefs(context).getString(PREF, DEFAULT);
        for (String id : TextUtils.split(raw == null ? DEFAULT : raw, ","))
            if (entry(id) != null && !chosen.contains(id) && chosen.size() < SLOTS) chosen.add(id);
        if (chosen.isEmpty()) chosen.addAll(Arrays.asList(TextUtils.split(DEFAULT, ",")));
    }

    private void save() {
        Dash.prefs(context).edit().putString(PREF, TextUtils.join(",", chosen)).apply();
        bind();
    }

    private String label(String[] item) {
        return Dash.str(context, item[3], item[0]);
    }

    /** Catalog entries the device supports, plus any already chosen. */
    private List<String[]> offered() {
        List<String[]> list = new ArrayList<>();
        for (String[] item : CATALOG)
            if (chosen.contains(item[0]) || available(controller(item[0]))) list.add(item);
        return list;
    }

    private void edit() {
        final List<String[]> items = offered();
        final CharSequence[] labels = new CharSequence[items.size()];
        final boolean[] checked = new boolean[items.size()];
        final List<String> picked = new ArrayList<>(chosen);
        for (int i = 0; i < items.size(); i++) {
            labels[i] = label(items.get(i));
            checked[i] = picked.contains(items.get(i)[0]);
        }
        try {
            AlertDialog dialog = new AlertDialog.Builder(context)
                    .setTitle(Dash.str(context, "unica_dash_toggles_pick", "Choose up to 4 quick toggles"))
                    .setMultiChoiceItems(labels, checked, null)
                    .setNegativeButton(Dash.str(context, "unica_dash_cancel", "Cancel"), null)
                    .setNeutralButton(Dash.str(context, "unica_dash_toggles_reset", "Reset"), (d, w) -> {
                        chosen.clear();
                        chosen.addAll(Arrays.asList(TextUtils.split(DEFAULT, ",")));
                        save();
                    })
                    .setPositiveButton(Dash.str(context, "unica_dash_done", "Done"), (d, w) -> {
                        if (picked.isEmpty()) {
                            toast("unica_dash_toggles_min", "Pick at least one");
                            return;
                        }
                        chosen.clear();
                        chosen.addAll(picked);
                        save();
                    })
                    .create();
            dialog.setOnShowListener(shown -> {
                final ListView list = dialog.getListView();
                list.setOnItemClickListener((parent, view, position, id) -> {
                    String key = items.get(position)[0];
                    if (list.isItemChecked(position)) {
                        if (picked.size() >= SLOTS) {
                            list.setItemChecked(position, false);
                            toast("unica_dash_toggles_max", "You can pick up to 4");
                            return;
                        }
                        if (!picked.contains(key)) picked.add(key); // keeps tap order
                    } else {
                        picked.remove(key);
                    }
                });
            });
            dialog.show();
        } catch (Throwable failed) {
            Log.w(TAG, "Quick toggle picker failed", failed);
        }
    }

    private void replace(final int slot) {
        if (slot >= chosen.size()) {
            edit();
            return;
        }
        final List<String[]> items = offered();
        CharSequence[] labels = new CharSequence[items.size()];
        int current = -1;
        for (int i = 0; i < items.size(); i++) {
            labels[i] = label(items.get(i));
            if (items.get(i)[0].equals(chosen.get(slot))) current = i;
        }
        try {
            new AlertDialog.Builder(context)
                    .setTitle(Dash.str(context, "unica_dash_toggles_replace", "Replace this toggle"))
                    .setSingleChoiceItems(labels, current, (d, which) -> {
                        String key = items.get(which)[0];
                        int other = chosen.indexOf(key);
                        if (other >= 0) chosen.set(other, chosen.get(slot)); // swap places
                        chosen.set(slot, key);
                        save();
                        d.dismiss();
                    })
                    .setNegativeButton(Dash.str(context, "unica_dash_cancel", "Cancel"), null)
                    .show();
        } catch (Throwable failed) {
            Log.w(TAG, "Quick toggle replace failed", failed);
        }
    }

    private void toast(String name, String fallback) {
        Toast.makeText(context, Dash.str(context, name, fallback), Toast.LENGTH_SHORT).show();
    }

    /* ---------- controllers ---------- */

    private Object controller(String id) {
        if (controllers.containsKey(id)) return controllers.get(id);
        String[] item = entry(id);
        Object controller = null;
        if (item != null) {
            try {
                controller = Class.forName(item[1]).getConstructor(Context.class, String.class)
                        .newInstance(context, item[2]);
            } catch (Throwable missing) {
                Log.i(TAG, "Quick toggle " + id + " unavailable: " + missing);
            }
        }
        controllers.put(id, controller);
        return controller;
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
        // Older ViperPreferenceController builds also required the vendor driver file,
        // which Settings cannot stat; the tile only needs the control provider.
        if (controller.getClass().getName().equals(entry("viper")[1]) && viperReachable()) return true;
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

    private void toggle(int slot) {
        if (slot >= chosen.size()) return;
        String id = chosen.get(slot);
        Object controller = controller(id);
        if (!available(controller)) return;
        try {
            controller.getClass().getMethod("setChecked", boolean.class).invoke(controller, !checked(controller));
        } catch (Throwable failed) {
            Log.w(TAG, "Quick toggle " + id + " failed", failed);
        }
        bind();
    }

    /* ---------- view ---------- */

    private void bind() {
        if (root == null) return;
        for (int i = 0; i < SLOTS; i++) {
            String name = "unica_dash_t" + i;
            View tile = Dash.view(root, name);
            if (tile == null) continue;
            if (i >= chosen.size()) {
                tile.setVisibility(View.INVISIBLE); // keeps the 2x2 grid aligned
                continue;
            }
            tile.setVisibility(View.VISIBLE);
            String[] item = entry(chosen.get(i));
            Object controller = controller(item[0]);
            boolean available = available(controller);
            boolean on = available && checked(controller);
            Dash.background(tile, context, on ? "unica_dash_bg_toggle_on" : "unica_dash_bg_toggle_off");
            View icon = Dash.view(root, name + "_icon");
            if (icon instanceof ImageView) {
                int drawable = Dash.res(context, "drawable", item[4]);
                if (drawable != 0) ((ImageView) icon).setImageResource(drawable);
                Dash.background(icon, context, on ? "unica_dash_circle_on" : "unica_dash_circle_off");
                ((ImageView) icon).setImageTintList(android.content.res.ColorStateList.valueOf(
                        Dash.color(context, on ? "unica_dash_icon_on_fg" : "unica_dash_icon_off_fg", 0xFFFFFFFF)));
            }
            Dash.text(root, name + "_title", label(item));
            Dash.text(root, name + "_state", !available ? Dash.str(context, "unica_dash_unavailable", "Unavailable")
                    : on ? Dash.str(context, "unica_dash_on", "On") : Dash.str(context, "unica_dash_off", "Off"));
            tile.setAlpha(available ? 1f : 0.5f);
        }
        // Hide the second row entirely when it has nothing to show.
        View second = Dash.view(root, "unica_dash_trow1");
        if (second != null) second.setVisibility(chosen.size() > 2 ? View.VISIBLE : View.GONE);
    }
}
