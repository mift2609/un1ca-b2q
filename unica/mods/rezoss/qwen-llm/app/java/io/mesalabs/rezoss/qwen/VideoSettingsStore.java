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
    static synchronized void save(Context c, String value) throws Exception {
        value = value == null ? "" : value.trim();
        if (value.length() < 8 || value.length() > 4096 || !value.matches("[!-~]+"))
            throw new IllegalArgumentException("Enter a single-line Google API key without spaces.");
        if (!prefs(c).edit().putString("key", encrypt(value)).putBoolean("enabled", false).commit())
            throw new java.io.IOException("Cannot save Google API key");
        VideoProvider.cancelAll();
    }
    static synchronized String key(Context c) throws Exception {
        String encrypted = prefs(c).getString("key", "");
        if (encrypted.isEmpty()) throw new IllegalStateException("Save a Google video API key first.");
        return decrypt(encrypted);
    }
    static synchronized void clear(Context c) {
        prefs(c).edit().remove("key").putBoolean("enabled", false).commit();
        VideoProvider.cancelAll();
        try { KeyStore store=KeyStore.getInstance("AndroidKeyStore");store.load(null);store.deleteEntry(KEY_ALIAS); }
        catch (Exception ignored) {}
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
