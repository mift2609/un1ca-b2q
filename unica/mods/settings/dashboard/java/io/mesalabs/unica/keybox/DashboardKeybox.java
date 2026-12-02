// SPDX-License-Identifier: GPL-3.0-or-later
package io.mesalabs.unica.keybox;

import android.content.ContentResolver;
import android.content.Context;
import android.provider.Settings;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Read-only view of the keybox that routes Google Play services, the same
 * selection ProfileStatus and the TEE Simulator backend use. Lives in this
 * package to reuse the package-private Profiles and Keybox parsers.
 */
public final class DashboardKeybox {
    private DashboardKeybox() {}

    /** {display name, XML} of the active keybox, or null when none is configured. */
    public static String[] active(Context context) {
        try {
            ContentResolver resolver = context.getContentResolver();
            String legacy = Settings.Secure.getString(resolver, "unica_keybox_data");
            String raw = Settings.Secure.getString(resolver, Profiles.SETTING);
            JSONObject root;
            try {
                root = Profiles.load(raw);
            } catch (Exception strict) {
                // Display only: a config written by a newer TEE Simulator may use
                // values this build's validator does not know yet. The file name
                // and routing are still readable, so do not report "No keybox".
                root = new JSONObject(raw);
            }
            JSONArray rows = root.getJSONArray("profiles");
            JSONObject selected = null, fallback = null;
            for (int i = 0; i < rows.length(); i++) {
                JSONObject profile = rows.getJSONObject(i);
                if ("all".equals(profile.optString("scope"))) fallback = profile;
                JSONArray apps = profile.optJSONArray("apps");
                if (apps == null) continue;
                for (int j = 0; j < apps.length(); j++)
                    if ("com.google.android.gms".equals(apps.optString(j))) selected = profile;
            }
            if (selected == null) selected = fallback;
            if (selected == null) return null;
            String xml = Profiles.xml(root, selected, legacy);
            if (xml == null || xml.isEmpty()) return null;
            String keybox = selected.optString("keybox", "current");
            String name = "current".equals(keybox)
                    ? Profiles.keyboxName(Settings.Secure.getString(resolver, "unica_keybox_metadata"), xml)
                    : keybox;
            return new String[] {name, xml};
        } catch (Throwable invalid) {
            return null;
        }
    }

    public static String sha(String xml) {
        try {
            return Profiles.fingerprint(xml);
        } catch (Throwable invalid) {
            return null;
        }
    }

    /**
     * True when any certificate serial is on Google's revocation list.
     * Keybox.parse(xml, aosp) trusts either Google roots (false) or only the
     * AOSP test roots (true), so try Google first, then the AOSP test keybox.
     */
    public static boolean revoked(String xml, Set<String> serials) throws Exception {
        Keybox keybox;
        try {
            keybox = Keybox.parse(xml, false);
        } catch (Exception google) {
            try {
                keybox = Keybox.parse(xml, true);
            } catch (Exception aosp) {
                throw google;
            }
        }
        return keybox.revoked(serials);
    }
}
