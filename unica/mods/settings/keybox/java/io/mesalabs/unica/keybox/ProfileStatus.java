/* Copyright (c) 2026 Rezoss
 * SPDX-License-Identifier: GPL-3.0-or-later */
package io.mesalabs.unica.keybox;

import android.content.Context;
import android.provider.Settings;
import org.json.*;

/** The global integrity summary follows the profile routing Google Play services. */
public final class ProfileStatus {
    private ProfileStatus() {}
    public static String keybox(Context context) {
        return select(Settings.Secure.getString(context.getContentResolver(), Profiles.SETTING),
            Settings.Secure.getString(context.getContentResolver(), "unica_keybox_data"));
    }
    static String select(String raw, String legacy) {
        try {
            JSONObject root=Profiles.load(raw);
            JSONArray rows=root.getJSONArray("profiles");
            JSONObject selected=null, fallback=null;
            for(int i=0;i<rows.length();i++) {
                JSONObject p=rows.getJSONObject(i);
                if(p.getString("scope").equals("all")) fallback=p;
                JSONArray apps=p.getJSONArray("apps");
                for(int j=0;j<apps.length();j++)
                    if(apps.getString(j).equals("com.google.android.gms")) selected=p;
            }
            if(selected==null) selected=fallback;
            return selected==null?null:Profiles.xml(root,selected,legacy);
        } catch(Exception invalid) {
            // Never report the unrelated legacy signer for an invalid profile configuration.
            return null;
        }
    }
}
