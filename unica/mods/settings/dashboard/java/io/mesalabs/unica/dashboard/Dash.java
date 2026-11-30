// SPDX-License-Identifier: GPL-3.0-or-later
package io.mesalabs.unica.dashboard;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.text.format.DateFormat;
import android.text.format.DateUtils;
import android.view.View;
import android.widget.TextView;
import java.util.Date;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Shared helpers for the UN1CA Settings dashboard. Every lookup fails soft. */
public final class Dash {
    static final String PREFS = "unica_dashboard";
    static final String SETTINGS = "com.android.settings";
    private static final String TEE_PACKAGE = "io.mesalabs.unica.teesettings";
    private static final String TEE_ACTIVITY = "io.mesalabs.unica.keybox.RomSettingsActivity";
    private static final Pattern COMMIT = Pattern.compile("(?<![0-9a-z])([0-9a-f]{7,40})(?![0-9a-z])");

    private Dash() {}

    static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static String prop(String key, String fallback) {
        try {
            return (String) Class.forName("android.os.SystemProperties")
                    .getMethod("get", String.class, String.class).invoke(null, key, fallback);
        } catch (Throwable unavailable) {
            return fallback;
        }
    }

    /** The commit ID embedded in ro.unica.version, without any -dirty suffix. */
    static String commit() {
        return commit(prop("ro.unica.version", ""));
    }

    static String commit(String version) {
        Matcher matcher = COMMIT.matcher(version.toLowerCase(Locale.ROOT));
        String last = null;
        while (matcher.find()) last = matcher.group(1);
        return last;
    }

    static int res(Context context, String type, String name) {
        try {
            return context.getResources().getIdentifier(name, type, context.getPackageName());
        } catch (Throwable missing) {
            return 0;
        }
    }

    static String str(Context context, String name, String fallback, Object... args) {
        try {
            int id = res(context, "string", name);
            if (id != 0) return args.length == 0 ? context.getString(id) : context.getString(id, args);
        } catch (Throwable ignored) {
        }
        return args.length == 0 ? fallback : String.format(Locale.ROOT, fallback, args);
    }

    static int color(Context context, String name, int fallback) {
        try {
            int id = res(context, "color", name);
            return id == 0 ? fallback : context.getColor(id);
        } catch (Throwable missing) {
            return fallback;
        }
    }

    static View view(View root, String name) {
        if (root == null) return null;
        int id = res(root.getContext(), "id", name);
        return id == 0 ? null : root.findViewById(id);
    }

    static void text(View root, String name, CharSequence value) {
        View view = view(root, name);
        if (view instanceof TextView) ((TextView) view).setText(value);
    }

    static void text(View root, String name, CharSequence value, String colorName) {
        View view = view(root, name);
        if (!(view instanceof TextView)) return;
        ((TextView) view).setText(value);
        ((TextView) view).setTextColor(color(root.getContext(), colorName, 0xFF808080));
    }

    /** Scalloped status badge: the shape takes the state's container colour, the icon its on-colour. */
    static void badge(View root, String prefix, String colorName) {
        if (root == null) return;
        Context c = root.getContext();
        String tone = Status.OK.equals(colorName) ? "okc" : Status.BAD.equals(colorName) ? "ec"
                : Status.INFO.equals(colorName) ? "pc" : "s_top";
        String glyph = Status.OK.equals(colorName) ? "check" : Status.BAD.equals(colorName) ? "alert"
                : Status.INFO.equals(colorName) ? "download" : "dash";
        View shape = view(root, prefix + "_badge");
        if (shape instanceof android.widget.ImageView)
            ((android.widget.ImageView) shape).setImageTintList(android.content.res.ColorStateList.valueOf(color(c, "unica_m3_" + tone, 0xFFE2E2E9)));
        View icon = view(root, prefix + "_badge_icon");
        if (icon instanceof android.widget.ImageView) {
            int id = res(c, "drawable", "ic_unica_m3_" + glyph);
            if (id != 0) ((android.widget.ImageView) icon).setImageResource(id);
            ((android.widget.ImageView) icon).setImageTintList(android.content.res.ColorStateList.valueOf(color(c, "unica_m3_on_" + tone, 0xFF44474E)));
        }
    }

    static void onClick(View root, String name, View.OnClickListener listener) {
        View view = view(root, name);
        if (view != null) view.setOnClickListener(listener);
    }

    static void background(View view, Context context, String drawable) {
        int id = res(context, "drawable", drawable);
        if (view != null && id != 0) view.setBackgroundResource(id);
    }

    static void open(Context context, String pkg, String cls) {
        try {
            Intent intent = new Intent().setClassName(pkg, cls);
            if (!(context instanceof Activity)) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(intent);
        } catch (Throwable unavailable) {
        }
    }

    static boolean installed(Context context, String pkg) {
        try {
            context.getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (Throwable missing) {
            return false;
        }
    }

    /** Same routing the TEE mod applies to the Manage Keybox row at build time. */
    static void openKeybox(Context context) {
        if (installed(context, TEE_PACKAGE)) open(context, TEE_PACKAGE, TEE_ACTIVITY);
        else open(context, SETTINGS, "io.mesalabs.unica.keybox.KeyboxActivity");
    }

    static String time(Context context, long millis) {
        Date date = new Date(millis);
        return DateUtils.isToday(millis) ? DateFormat.getTimeFormat(context).format(date)
                : DateFormat.getDateFormat(context).format(date);
    }

    /* Restart tracking: a reboot prompt that was shown but not acted on keeps
     * the banner visible until the device actually restarts. */

    /** Called from Utils.createRebootDialog (patch 0019). */
    public static void trackRebootDialog(Dialog dialog) {
        if (dialog == null) return;
        try {
            final Context context = dialog.getContext();
            dialog.setOnShowListener(shown -> markRestart(context));
        } catch (Throwable ignored) {
        }
    }

    private static long bootMinute() {
        return (System.currentTimeMillis() - SystemClock.elapsedRealtime()) / 60000L;
    }

    static void markRestart(Context context) {
        prefs(context).edit().putLong("restart_boot", bootMinute()).apply();
    }

    static boolean restartPending(Context context) {
        long boot = prefs(context).getLong("restart_boot", Long.MIN_VALUE);
        return boot != Long.MIN_VALUE && Math.abs(boot - bootMinute()) <= 2;
    }

    static void clearRestart(Context context) {
        prefs(context).edit().remove("restart_boot").apply();
    }
}
