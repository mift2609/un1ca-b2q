/* Copyright (c) 2026 Rezoss
 * SPDX-License-Identifier: GPL-3.0-or-later */
package io.mesalabs.unica.keybox;
import org.json.*;
public final class ProfileStatusTest {
    static void check(boolean b){if(!b)throw new AssertionError();}
    public static void main(String[] args)throws Exception{
        check("legacy".equals(ProfileStatus.select(null,"legacy")));
        JSONObject root=Profiles.defaults();
        root.getJSONObject("keyboxes").put("New.xml","named");
        JSONObject p=root.getJSONArray("profiles").getJSONObject(0);
        p.put("keybox","New.xml");
        check("named".equals(ProfileStatus.select(root.toString(),"revoked legacy")));
        p.put("apps",new JSONArray());
        check("named".equals(ProfileStatus.select(root.toString(),"legacy")));
        root.getJSONObject("keyboxes").put("Gms.xml","gms signer");
        root.getJSONArray("profiles").put(Profiles.profile("gms").put("keybox","Gms.xml").put("apps",new JSONArray().put("com.google.android.gms")));
        check("gms signer".equals(ProfileStatus.select(root.toString(),"legacy")));
        root.getJSONArray("profiles").remove(1);
        p.put("scope","selected");
        check(ProfileStatus.select(root.toString(),"legacy")==null);
        p.put("scope","all").put("keybox","missing.xml");
        check(ProfileStatus.select(root.toString(),"legacy")==null);
        check(ProfileStatus.select("broken","legacy")==null);
        p.put("keybox","current");
        check("legacy".equals(ProfileStatus.select(root.toString(),"legacy")));
        System.out.println("Profile status tests passed: named, explicit GMS, fallback, legacy, missing and invalid configuration");
    }
}
