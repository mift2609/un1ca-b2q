// SPDX-License-Identifier: GPL-3.0-or-later
package io.mesalabs.unica.dashboard;

import android.content.Context;
import android.content.SharedPreferences;
import io.mesalabs.unica.keybox.DashboardKeybox;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigInteger;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONObject;

/**
 * Network checks behind the status card: OTA availability from the public
 * release folder page and keybox revocation from Google's attestation list.
 * Results are cached in SharedPreferences; the card re-renders on change.
 */
final class Checks {
    /** Same public folder OtaActivity opens for manual downloads. */
    private static final String FOLDER = "1AwB5M1gD24vCJm97u0CtZSdWzF0Vus7B";
    private static final String FOLDER_PAGE = "https://drive.google.com/embeddedfolderview?id=" + FOLDER;
    private static final String REVOCATIONS = "https://android.googleapis.com/attestation/status";
    /** OTA_ddmmyy-hhmmss_basecommit-newcommit_..., see scripts/README-release-ota.txt. */
    private static final Pattern OTA = Pattern.compile(
            "OTA_(\\d{6})-(\\d{6})_([0-9a-f]{7,40})-([0-9a-f]{7,40})_[A-Za-z0-9_.\\-]*?\\.zip");

    static volatile boolean otaChecking, keyboxChecking;

    private Checks() {}

    static void runAsync(Context context, final boolean ota, final boolean keybox) {
        final Context app = context.getApplicationContext();
        if (ota) otaChecking = true;
        if (keybox) keyboxChecking = true;
        new Thread(() -> {
            if (ota) ota(app);
            if (keybox) keybox(app);
        }, "unica-dashboard-check").start();
    }

    /**
     * Checks the active keybox now when it has no verdict yet: first run, or a
     * different keybox picked in the TEE Simulator. A failed attempt for the
     * same keybox is retried after RETRY so an offline device is not hammered.
     */
    static void keyboxIfUnchecked(Context context) {
        if (keyboxChecking) return;
        try {
            String[] active = DashboardKeybox.active(context);
            if (active == null) return;
            String sha = DashboardKeybox.sha(active[1]);
            SharedPreferences p = Dash.prefs(context);
            if (sha == null || sha.equals(p.getString("kb_sha", null))) return;
            if (sha.equals(p.getString("kb_failed_sha", null))
                    && System.currentTimeMillis() - p.getLong("kb_failed", 0) < RETRY) return;
            runAsync(context, false, true);
        } catch (Throwable ignored) {
        }
    }

    private static final long RETRY = 10L * 60 * 1000;

    static void ota(Context context) {
        String state = "error", file = null, target = null;
        try {
            String commit = Dash.commit();
            if (commit == null) throw new IOException("ROM commit unknown");
            String page = get(FOLDER_PAGE, 4 * 1024 * 1024);
            if (!page.contains("flip-entry")) throw new IOException("Unexpected folder page");
            String[] match = pick(page, commit);
            if (match != null) {
                file = match[0];
                target = match[1];
            }
            state = file == null ? "none" : "available";
        } catch (Throwable failed) {
            state = "error";
        } finally {
            otaChecking = false;
            Dash.prefs(context).edit().putString("ota_state", state).putString("ota_file", file)
                    .putString("ota_target", target).putLong("ota_checked", System.currentTimeMillis()).apply();
        }
    }

    static void keybox(Context context) {
        SharedPreferences.Editor edit = Dash.prefs(context).edit();
        String sha = null;
        try {
            String[] active = DashboardKeybox.active(context);
            if (active == null) {
                edit.remove("kb_sha").putString("kb_state", "none");
                return;
            }
            sha = DashboardKeybox.sha(active[1]);
            boolean revoked = DashboardKeybox.revoked(active[1], revocations());
            edit.putString("kb_sha", sha).putString("kb_state", revoked ? "revoked" : "valid").remove("kb_failed_sha");
        } catch (Throwable unavailable) {
            android.util.Log.w("UnicaDashboard", "Keybox revocation check failed: " + unavailable);
            // Keep the previous verdict; the tile shows "Couldn't check" for this keybox.
            edit.putLong("kb_failed", System.currentTimeMillis()).putString("kb_failed_sha", sha);
        } finally {
            keyboxChecking = false;
            edit.putLong("kb_checked", System.currentTimeMillis()).apply();
        }
    }

    /** Newest OTA whose base commit is this ROM's commit: {file name, target commit}, or null. */
    static String[] pick(String page, String commit) {
        Matcher matcher = OTA.matcher(page);
        String[] best = null;
        long newest = -1;
        while (matcher.find()) {
            if (!sameCommit(matcher.group(3), commit)) continue;
            long key = sortKey(matcher.group(1), matcher.group(2));
            if (key > newest) {
                newest = key;
                best = new String[] {matcher.group(0), matcher.group(4)};
            }
        }
        return best;
    }

    static boolean sameCommit(String a, String b) {
        a = a.toLowerCase(Locale.ROOT);
        b = b.toLowerCase(Locale.ROOT);
        int n = Math.min(a.length(), b.length());
        return n >= 7 && a.regionMatches(0, b, 0, n);
    }

    /** ddmmyy + hhmmss as a sortable yymmddhhmmss number. */
    static long sortKey(String date, String time) {
        return Long.parseLong(date.substring(4, 6) + date.substring(2, 4) + date.substring(0, 2) + time);
    }

    private static Set<String> revocations() throws Exception {
        JSONObject entries = new JSONObject(get(REVOCATIONS, 16 * 1024 * 1024)).getJSONObject("entries");
        Set<String> revoked = new HashSet<>();
        Iterator<String> keys = entries.keys();
        while (keys.hasNext()) revoked.add(new BigInteger(keys.next(), 16).toString(16));
        return revoked;
    }

    private static String get(String address, int limit) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(address).openConnection();
        connection.setConnectTimeout(15000);
        connection.setReadTimeout(30000);
        connection.setInstanceFollowRedirects(true);
        connection.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) UN1CA-Settings");
        try {
            int code = connection.getResponseCode();
            if (code != 200) throw new IOException("HTTP " + code);
            try (InputStream in = connection.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buffer = new byte[64 * 1024];
                int read, total = 0;
                while ((read = in.read(buffer)) > 0) {
                    total += read;
                    if (total > limit) throw new IOException("Response too large");
                    out.write(buffer, 0, read);
                }
                return out.toString("UTF-8");
            }
        } finally {
            connection.disconnect();
        }
    }
}
