// SPDX-License-Identifier: GPL-3.0-or-later
package io.mesalabs.rezoss.qwen;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.util.Base64;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Key-owning Zoom enhancer fallback for Gallery. Gallery passes an upright JPEG and an
 * output file descriptor; one Gemini image request is made per call, never retried.
 */
public final class ImageProvider extends ContentProvider {
    private static final String GALLERY = "com.sec.android.gallery3d";
    private static final String TAG = "UN1CA_ZOOM";
    private static final int MAX_INPUT = 20 * 1024 * 1024;
    private static final int MAX_OUTPUT = 64 * 1024 * 1024;
    private static final String PROMPT =
        "This photo was taken with a very high digital zoom on a phone and is soft, noisy and"
        + " over-sharpened. Restore it as if it had been captured by a high-quality telephoto"
        + " lens: recover natural fine detail and texture, remove noise, blur and compression"
        + " artifacts. Keep the exact framing, perspective, composition, colors, lighting, text"
        + " and every object unchanged. Do not add, remove, move or restyle anything.";
    private static final AtomicBoolean BUSY = new AtomicBoolean();

    @Override public boolean onCreate() { return true; }

    private void authorize() {
        try {
            PackageManager pm = getContext().getPackageManager();
            int caller = Binder.getCallingUid();
            if (caller != pm.getApplicationInfo(GALLERY, 0).uid
                    || pm.checkSignatures(caller, getContext().getApplicationInfo().uid) != PackageManager.SIGNATURE_MATCH)
                throw new SecurityException("Gallery signature/UID required");
        } catch (PackageManager.NameNotFoundException e) {
            throw new SecurityException("Gallery unavailable");
        }
    }

    @Override public Bundle call(String method, String arg, Bundle extras) {
        authorize();
        Bundle out = new Bundle();
        long identity = Binder.clearCallingIdentity();
        try {
            if ("config".equals(method)) {
                out.putBoolean("enabled", ImageSettingsStore.enabled(getContext()));
                out.putString("model", ImageSettingsStore.model(getContext()));
                return out;
            }
            if (!"enhance".equals(method) || extras == null) throw new IllegalArgumentException("Unknown zoom request");
            if (!ImageSettingsStore.enabled(getContext())) return fail(out, "Zoom enhancer API fallback is disabled");
            if (!BUSY.compareAndSet(false, true)) return fail(out, "Another zoom enhancement is running");
            try {
                return enhance(extras, out);
            } finally {
                BUSY.set(false);
            }
        } finally {
            Binder.restoreCallingIdentity(identity);
        }
    }

    private static Bundle fail(Bundle out, String message) {
        out.putBoolean("ok", false);
        out.putString("error", message);
        return out;
    }

    private Bundle enhance(Bundle extras, Bundle out) {
        String stage = "prepare";
        ParcelFileDescriptor in = extras.getParcelable("input"), dst = extras.getParcelable("output");
        try {
            if (in == null || dst == null) throw new IOException("Missing image descriptors");
            int width = extras.getInt("width"), height = extras.getInt("height");
            byte[] jpeg;
            try (InputStream s = new ParcelFileDescriptor.AutoCloseInputStream(in)) { in = null; jpeg = read(s, MAX_INPUT); }
            if (jpeg.length < 4 || (jpeg[0] & 0xff) != 0xff || (jpeg[1] & 0xff) != 0xd8) throw new IOException("Input is not JPEG");
            boolean openrouter = "openrouter".equals(ImageSettingsStore.provider(getContext()));
            String model = ImageSettingsStore.model(getContext());
            String key = ImageSettingsStore.key(getContext());
            String b64 = Base64.encodeToString(jpeg, Base64.NO_WRAP);
            JSONObject body = openrouter
                ? new JSONObject().put("model", model)
                    .put("messages", new JSONArray().put(new JSONObject().put("role", "user").put("content", new JSONArray()
                        .put(new JSONObject().put("type", "text").put("text", PROMPT))
                        .put(new JSONObject().put("type", "image_url").put("image_url",
                            new JSONObject().put("url", "data:image/jpeg;base64," + b64))))))
                    .put("modalities", new JSONArray().put("image").put("text"))
                    .put("image_config", new JSONObject().put("aspect_ratio", aspect(width, height)).put("image_size", "2K"))
                : new JSONObject()
                    .put("contents", new JSONArray().put(new JSONObject().put("role", "user").put("parts", new JSONArray()
                        .put(new JSONObject().put("text", PROMPT))
                        .put(new JSONObject().put("inline_data", new JSONObject().put("mime_type", "image/jpeg").put("data", b64))))))
                    .put("generationConfig", new JSONObject()
                        .put("responseModalities", new JSONArray().put("IMAGE"))
                        .put("imageConfig", new JSONObject().put("aspectRatio", aspect(width, height)).put("imageSize", "2K")));
            b64 = null;
            stage = "submit";
            HttpURLConnection c = (HttpURLConnection) new URL(ImageSettingsStore.endpoint(getContext())).openConnection();
            byte[] reply;
            try {
                c.setConnectTimeout(20000);
                c.setReadTimeout(150000);
                c.setInstanceFollowRedirects(false);
                c.setRequestMethod("POST");
                if (openrouter) c.setRequestProperty("Authorization", "Bearer " + key);
                else c.setRequestProperty("x-goog-api-key", key);
                c.setRequestProperty("Content-Type", "application/json");
                c.setDoOutput(true);
                byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
                c.setFixedLengthStreamingMode(bytes.length);
                try (OutputStream os = c.getOutputStream()) { os.write(bytes); }
                int status = c.getResponseCode();
                if (status < 200 || status >= 300) throw new IOException("HTTP " + status + errorDetail(c, key));
                stage = "response";
                reply = read(c.getInputStream(), MAX_OUTPUT);
            } finally {
                c.disconnect();
            }
            byte[] image = image(new JSONObject(new String(reply, StandardCharsets.UTF_8)));
            stage = "write";
            try (OutputStream os = new ParcelFileDescriptor.AutoCloseOutputStream(dst)) { dst = null; os.write(image); }
            out.putBoolean("ok", true);
            out.putString("mime", mime(image));
            return out;
        } catch (Exception e) {
            String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            message = message.replaceAll("[A-Za-z0-9_+/=-]{48,}", "[data redacted]").replaceAll("[\\r\\n\\t]+", " ");
            message = message.substring(0, Math.min(300, message.length()));
            android.util.Log.e(TAG, stage + " " + e.getClass().getSimpleName() + ": " + message);
            return fail(out, stage + ": " + message);
        } finally {
            close(in);
            close(dst);
        }
    }

    /** Nearest Gemini-supported aspect ratio for the upright source. */
    static String aspect(int w, int h) {
        if (w <= 0 || h <= 0) return "1:1";
        String[] names = {"1:1", "2:3", "3:2", "3:4", "4:3", "4:5", "5:4", "9:16", "16:9", "21:9"};
        double[] values = {1, 2 / 3.0, 3 / 2.0, 3 / 4.0, 4 / 3.0, 4 / 5.0, 5 / 4.0, 9 / 16.0, 16 / 9.0, 21 / 9.0};
        double r = (double) w / h;
        int best = 0;
        for (int i = 1; i < values.length; i++)
            if (Math.abs(Math.log(values[i] / r)) < Math.abs(Math.log(values[best] / r))) best = i;
        return names[best];
    }

    private static byte[] image(JSONObject reply) throws IOException {
        JSONArray choices = reply.optJSONArray("choices");
        if (choices != null) return openRouterImage(reply, choices);
        JSONArray candidates = reply.optJSONArray("candidates");
        if (candidates == null || candidates.length() == 0) {
            JSONObject feedback = reply.optJSONObject("promptFeedback");
            throw new IOException("No image returned" + (feedback != null ? " (" + feedback.optString("blockReason") + ")" : ""));
        }
        JSONObject content = candidates.optJSONObject(0).optJSONObject("content");
        JSONArray parts = content == null ? null : content.optJSONArray("parts");
        for (int i = 0; parts != null && i < parts.length(); i++) {
            JSONObject part = parts.optJSONObject(i);
            JSONObject data = part.optJSONObject("inlineData");
            if (data == null) data = part.optJSONObject("inline_data");
            if (data != null && data.optString("data").length() > 0) return Base64.decode(data.optString("data"), Base64.DEFAULT);
        }
        throw new IOException("No image part (finishReason=" + candidates.optJSONObject(0).optString("finishReason") + ")");
    }

    /** OpenRouter: choices[0].message.images[].image_url.url holds a data: URL. */
    private static byte[] openRouterImage(JSONObject reply, JSONArray choices) throws IOException {
        JSONObject choice = choices.optJSONObject(0);
        JSONObject message = choice == null ? null : choice.optJSONObject("message");
        JSONArray images = message == null ? null : message.optJSONArray("images");
        for (int i = 0; images != null && i < images.length(); i++) {
            JSONObject img = images.optJSONObject(i);
            JSONObject url = img == null ? null : img.optJSONObject("image_url");
            String data = url == null ? "" : url.optString("url");
            int comma = data.indexOf(',');
            if (data.startsWith("data:") && comma > 0) return Base64.decode(data.substring(comma + 1), Base64.DEFAULT);
        }
        JSONObject error = reply.optJSONObject("error");
        throw new IOException(error != null ? "Provider error: " + error.optString("message")
            : "No image returned (finish_reason=" + (choice == null ? "" : choice.optString("finish_reason")) + ")");
    }

    private static String mime(byte[] b) {
        if (b.length > 8 && (b[0] & 0xff) == 0x89 && b[1] == 'P') return "image/png";
        if (b.length > 12 && b[8] == 'W' && b[9] == 'E') return "image/webp";
        return "image/jpeg";
    }

    private static String errorDetail(HttpURLConnection c, String key) {
        try (InputStream e = c.getErrorStream()) {
            if (e == null) return "";
            JSONObject error = new JSONObject(new String(read(e, 64 * 1024), StandardCharsets.UTF_8)).optJSONObject("error");
            String m = error == null ? "" : error.optString("message");
            return m.isEmpty() ? "" : ": " + m.replace(key, "[key redacted]");
        } catch (Exception ignored) {
            return "";
        }
    }

    private static byte[] read(InputStream in, int limit) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        byte[] buffer = new byte[65536];
        int n;
        while ((n = in.read(buffer)) != -1) {
            if (bytes.size() + n > limit) throw new IOException("Data exceeds limit");
            bytes.write(buffer, 0, n);
        }
        return bytes.toByteArray();
    }

    private static void close(Closeable c) { if (c != null) try { c.close(); } catch (IOException ignored) {} }

    @Override public String getType(Uri u) { return "application/octet-stream"; }
    @Override public Cursor query(Uri u, String[] p, String s, String[] a, String o) { throw new UnsupportedOperationException(); }
    @Override public Uri insert(Uri u, ContentValues v) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri u, ContentValues v, String s, String[] a) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri u, String s, String[] a) { throw new UnsupportedOperationException(); }
}
