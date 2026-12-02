// SPDX-License-Identifier: GPL-3.0-or-later
package io.mesalabs.rezoss.qwen;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import java.security.KeyStore;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Independent video key; text-provider changes cannot overwrite it. */
final class VideoSettingsStore {
    static final String MODEL = "gemini-omni-1.2-flash";
    static final String ENDPOINT = "https://generativelanguage.googleapis.com/v1beta/interactions";
    private static final String PREFS = "video_generator";
    private static final String KEY_ALIAS = "unica_video_google_key_v1";
    private static final String KEY_AAD = "io.mesalabs.rezoss.qwen.video_key.v1";
    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE); }
    static boolean enabled(Context c) { return prefs(c).getBoolean("enabled", false); }
    static boolean hasKey(Context c) { return !prefs(c).getString("key", "").isEmpty(); }
    static synchronized void select(Context c, boolean enabled) throws Exception {
        if (enabled) key(c);
        if (!prefs(c).edit().putBoolean("enabled", enabled).commit()) throw new java.io.IOException("Cannot save video backend");
        if (!enabled) VideoProvider.cancelAll();
    }
    static String provider(Context c) { return prefs(c).getString("provider", "google"); }
    private static String profile(String provider,String field){return "profile_"+provider+"_"+field;}
    static String endpoint(Context c,String provider){
        return prefs(c).getString(profile(provider,"endpoint"),provider.equals(provider(c))?
                endpoint(c):"google".equals(provider)?ENDPOINT:"openrouter".equals(provider)?
                "https://openrouter.ai/api/v1/videos":"");
    }
    static String model(Context c,String provider){
        String saved=prefs(c).getString(profile(provider,"model"),provider.equals(provider(c))?
                prefs(c).getString("model",""):"");
        return saved.isEmpty()&&!"custom".equals(provider)?"google/gemini-omni-1.2-flash":saved;
    }
    static String endpoint(Context c) { return prefs(c).getString("endpoint", ENDPOINT); }
    static String model(Context c) { return prefs(c).getString("model", MODEL); }
    static String label(Context c) {
        return "google".equals(provider(c)) ? "Google Gemini Omni API" : "openrouter".equals(provider(c)) ? "OpenRouter API" : "Custom API";
    }
    static synchronized void save(Context c, String value) throws Exception {
        save(c, provider(c), endpoint(c), model(c), value);
    }
    static synchronized void save(Context c, String provider, String endpoint, String model, String value) throws Exception {
        if (!provider.matches("google|openrouter|custom")) throw new IllegalArgumentException("Choose a video provider.");
        endpoint = endpoint.trim(); model = model.trim(); value = value == null ? "" : value.trim();
        try {
            java.net.URI uri = java.net.URI.create(endpoint);
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null
                    || uri.getQuery() != null || uri.getFragment() != null || endpoint.length() > 2048)
                throw new IllegalArgumentException();
        } catch (IllegalArgumentException e) { throw new IllegalArgumentException("Enter an HTTPS video endpoint without credentials, query or fragment."); }
        if ("google".equals(provider) && !ENDPOINT.equals(endpoint)
                || "openrouter".equals(provider) && !"https://openrouter.ai/api/v1/videos".equals(endpoint))
            throw new IllegalArgumentException("Use the provider's video endpoint or choose Custom API.");
        if (model.isEmpty() || model.length() > 256 || !model.matches("[!-~]+"))
            throw new IllegalArgumentException("Enter a single-line video model ID without spaces.");
        String savedEndpoint=endpoint(c,provider);
        String savedKey=prefs(c).getString(profile(provider,"key"),
                provider.equals(provider(c))?prefs(c).getString("key",""):"");
        if (value.isEmpty() && (!endpoint.equals(savedEndpoint) || savedKey.isEmpty()))
            throw new IllegalArgumentException("Enter an API key for this provider and endpoint.");
        if (!value.isEmpty() && (value.length() < 8 || value.length() > 4096 || !value.matches("[!-~]+")))
            throw new IllegalArgumentException("Enter a single-line API key without spaces.");
        // Migrate the previously active legacy profile before replacing active fields.
        String previous=provider(c);
        String previousEndpoint=endpoint(c),previousModel=model(c),previousKey=prefs(c).getString("key","");
        String encrypted=value.isEmpty()?savedKey:encrypt(value);
        SharedPreferences.Editor editor = prefs(c).edit().putString("provider", provider).putString("endpoint", endpoint)
                .putString("model", model).putBoolean("enabled", false);
        editor.putString(profile(previous,"endpoint"),previousEndpoint)
                .putString(profile(previous,"model"),previousModel)
                .putString(profile(previous,"key"),previousKey);
        editor.putString(profile(provider,"endpoint"),endpoint)
                .putString(profile(provider,"model"),model)
                .putString(profile(provider,"key"),encrypted).putString("key",encrypted);
        if (!editor.commit()) throw new java.io.IOException("Cannot save video configuration");
        VideoProvider.cancelAll();
    }
    static synchronized String key(Context c) throws Exception {
        String encrypted = prefs(c).getString("key", "");
        if (encrypted.isEmpty()) throw new IllegalStateException("Save a video API key first.");
        return decrypt(encrypted);
    }
    static synchronized void clear(Context c) {
        prefs(c).edit().remove("key").remove(profile(provider(c),"key")).putBoolean("enabled", false).commit();
        VideoProvider.cancelAll();
        // Other provider profiles share this encryption key. Do not invalidate them.
    }

    private static SecretKey key(boolean create) throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if (store.containsAlias(KEY_ALIAS)) return (SecretKey) store.getKey(KEY_ALIAS, null);
        if (!create) throw new IllegalStateException("API key encryption key is unavailable.");
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build());
        return generator.generateKey();
    }

    private static String encrypt(String value) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key(true));
        cipher.updateAAD(KEY_AAD.getBytes("UTF-8"));
        byte[] iv = cipher.getIV();
        byte[] ciphertext = cipher.doFinal(value.getBytes("UTF-8"));
        byte[] packed = new byte[iv.length + ciphertext.length];
        System.arraycopy(iv, 0, packed, 0, iv.length);
        System.arraycopy(ciphertext, 0, packed, iv.length, ciphertext.length);
        return Base64.encodeToString(packed, Base64.NO_WRAP);
    }

    private static String decrypt(String encoded) throws Exception {
        byte[] packed = Base64.decode(encoded, Base64.NO_WRAP);
        if (packed.length < 29) throw new IllegalStateException("Saved API key is invalid.");
        byte[] iv = new byte[12];
        byte[] ciphertext = new byte[packed.length - iv.length];
        System.arraycopy(packed, 0, iv, 0, iv.length);
        System.arraycopy(packed, iv.length, ciphertext, 0, ciphertext.length);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key(false), new GCMParameterSpec(128, iv));
        cipher.updateAAD(KEY_AAD.getBytes("UTF-8"));
        return new String(cipher.doFinal(ciphertext), "UTF-8");
    }
}
