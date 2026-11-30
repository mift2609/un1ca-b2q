// SPDX-License-Identifier: GPL-3.0-or-later
package io.mesalabs.rezoss.qwen;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Zoom enhancer fallback routing. Reuses the Google key saved for the Video Generator
 * (encrypted by VideoSettingsStore); only the switch and image model live here.
 */
final class ImageSettingsStore {
    static final String ENDPOINT = "https://generativelanguage.googleapis.com/v1beta/models/";
    static final String OPENROUTER = "https://openrouter.ai/api/v1/chat/completions";
    static final String DEFAULT_MODEL = "gemini-3-pro-image-preview";
    private static final String PREFS = "zoom_enhancer";

    private ImageSettingsStore() {}

    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE); }

    /** Image routes reuse the Video Generator key: Google direct or OpenRouter. */
    static String provider(Context c) { return VideoSettingsStore.provider(c); }
    static boolean available(Context c) {
        String p = provider(c);
        return ("google".equals(p) || "openrouter".equals(p)) && VideoSettingsStore.hasKey(c);
    }
    static String label(Context c) { return "openrouter".equals(provider(c)) ? "OpenRouter" : "Google Gemini"; }
    static String endpoint(Context c) {
        return "openrouter".equals(provider(c)) ? OPENROUTER : ENDPOINT + model(c) + ":generateContent";
    }

    static boolean enabled(Context c) { return prefs(c).getBoolean("enabled", false) && available(c); }

    static synchronized void select(Context c, boolean enabled) throws Exception {
        if (enabled && !available(c)) throw new IllegalStateException("Save a Google or OpenRouter video API key first.");
        if (!prefs(c).edit().putBoolean("enabled", enabled).commit()) throw new java.io.IOException("Cannot save zoom settings");
    }

    /** Stored without a vendor prefix; OpenRouter gets "google/" added when no vendor is given. */
    static String model(Context c) {
        String m = prefs(c).getString("model", "");
        if (m.isEmpty()) m = DEFAULT_MODEL;
        if ("openrouter".equals(provider(c))) return m.contains("/") ? m : "google/" + m;
        return m.contains("/") ? m.substring(m.indexOf('/') + 1) : m;
    }

    static synchronized void saveModel(Context c, String model) throws Exception {
        model = model == null ? "" : model.trim();
        if (!model.isEmpty() && !model.matches("[A-Za-z0-9._-]{1,64}(/[A-Za-z0-9._:-]{1,128})?"))
            throw new IllegalArgumentException("Enter a Gemini image model ID, for example " + DEFAULT_MODEL + ".");
        if (!prefs(c).edit().putString("model", model).commit()) throw new java.io.IOException("Cannot save zoom model");
    }

    static String key(Context c) throws Exception {
        if (!available(c)) throw new IllegalStateException("Google or OpenRouter key required");
        return VideoSettingsStore.key(c);
    }
}
