/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.unica.genvideo;

import android.graphics.Bitmap;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;
import android.os.SystemClock;
import android.util.Base64;
import android.util.Log;
import com.samsung.android.connsource.connector.RequestCancellation;
import com.samsung.android.connsource.direct.scs.vgm.VgmConnData;
import com.samsung.android.lvmcommon.ai.AIDelegate;
import com.samsung.android.lvmmanager.ai.type.GenVideoOptions;
import com.samsung.android.lvmmanager.ai.type.GenVideoRequestContent;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.CancellationException;
import org.json.JSONArray;
import org.json.JSONObject;

/** Experimental SinarCloud Seedance backend. No Samsung credentials are forwarded. */
public final class GenVideoClient {
    private static final String TAG = "UN1CA_SEEDANCE";
    private static final String BASE = "https://ai.sinarcloud.com";
    private static final int MAX_RESPONSE = 96 * 1024 * 1024;
    private static final long DEADLINE_MS = 600000L;
    private static final ConcurrentHashMap<Object, Job> JOBS = new ConcurrentHashMap<>();
    private static final Semaphore SLOT = new Semaphore(1);

    private GenVideoClient() {}

    public static boolean tryStart(Object owner, VgmConnData data,
            AIDelegate.Callback callback, RequestCancellation cancellation, Runnable finished) {
        return tryStart(owner, data, callback, cancellation, finished, null);
    }

    public static boolean tryStart(Object owner, VgmConnData data,
            AIDelegate.Callback callback, RequestCancellation cancellation, Runnable finished, Context context) {
        if (!(data.getRequestContent() instanceof GenVideoRequestContent)) return false;
        Job job = new Job(owner, data, callback, cancellation, finished, context);
        if (JOBS.putIfAbsent(owner, job) != null) {
            throw new IllegalStateException("Seedance request already active for this client");
        }
        new Thread(job, "UN1CA-Seedance-request").start();
        return true;
    }

    public static void cancel(Object owner) {
        Job job = JOBS.get(owner);
        if (job != null) job.cancel();
    }

    private static String promptFor(GenVideoRequestContent content) {
        if (content.getMode() == GenVideoRequestContent.Mode.PROMPT) {
            String prompt = content.getPrompt();
            if (prompt == null || prompt.trim().isEmpty())
                throw new IllegalArgumentException("Enter a video prompt");
            return prompt;
        }
        String style = content.getStyle();
        String base = "Use the supplied reference images to identify the main subject and relevant visual details. Preserve the subject's recognizable identity while applying the requested visual transformation. Adapt actions to the subject: use natural expressions for people and appropriate movement for animals or objects. Infer unspecified settings and supporting elements from the references. Begin the requested animation immediately. Do not add text, logos, or unrelated subjects. ";
        if (style == null) throw new IllegalArgumentException("Missing video preset");
        switch (style) {
            case "retro_game": return base + "Detailed 16-bit pixel art side-scrolling animation of the main subject moving dynamically across an environment inferred from the reference images. Smooth horizontal camera tracking as the character performs one energetic action appropriate to the subject, such as a jump to collect a glowing, floating retro item in mid-air. Layered parallax background, crisp pixel textures, vibrant retro color palette, and classic arcade game animation physics.";
            case "diorama": return base + "Charming handcrafted stop-motion claymation diorama of the main subject inside a cozy, intricately detailed miniature setting inferred from the reference images. Subtle, slightly choppy stop-motion character animation with visible clay fingerprints, miniature craft textures, and tiny handmade props. Warm, focused overhead lighting and a shallow tilt-shift depth of field that emphasizes the miniature scale.";
            case "birthday": return base + "Warm cinematic slow-motion portrait of the main subject in a festive celebration setting. Colorful helium balloons float gently upward out of frame as vibrant confetti and streamers rain down through the air. For a person, transition naturally from a soft smile to a bright, joyful laugh; for an animal or object, use gentle, appropriate movement in the festive scene. Cozy indoor ambiance with glowing warm bokeh fairy lights in the background, shallow depth of field, soft 35mm film grain, and rich, inviting color tones.";
            case "good_vibes": return base + "Minimalist editorial studio portrait of the main subject against a clean, plain wall bathed in rich, warm golden-hour amber sunlight, casting a soft, elongated shadow behind them. Natural, relaxed subtle movement; for a person, a calm, confident expression toward the camera. Clean composition, warm analog color grading, soft directional lighting, and an effortless, serene mood.";
            case "snap_cuts": return base + "Candid, sun-drenched handheld montage of the main subject in a location or activity inferred from the reference images. Fast-paced, natural jump cuts shifting between intimate close-ups, candid motion shots, wide scenic frames, and warm, unposed interactions with the camera where appropriate to the subject. Bright natural sunlight, organic camera movement, authentic documentary feel, and vibrant, airy color tones.";
            case "doodle_deco": return base + "Vibrant mixed-media video of the main subject against a bold, solid-colored studio backdrop. Energetic, hand-drawn chalk and marker-style animations in white, yellow, pink, and light blue appear and dance dynamically around the subject, featuring sketchy outlines tracing their movement, twinkling stars, playful squiggles, and glowing accent shapes. High-contrast lighting, crisp editorial look, and upbeat pop-art energy.";
            case "collage": return base + "Animated scrapbook collage set against a textured, crumpled off-white paper background. A central Polaroid-style frame showcases the main subject, while surrounding white-bordered photo cutouts and paper stickers of secondary moments or objects drawn from the reference images pop into frame sequentially with subtle stop-motion jitter. Accented with hand-drawn pastel stars, playful doodles, and strips of patterned washi tape. Tactile paper craft aesthetic with lively, rhythmic pacing.";
            case "photo_booth": return base + "A four-panel 2x2 photo booth grid within a portrait canvas, framed by a soft pastel border, featuring the same main subject against a clean, neutral studio backdrop. The four panels animate and populate sequentially, each capturing a distinct, playful pose and candid expression for a person, or an appropriate variation in movement or viewing angle for an animal or object, before all four panels settle into gentle, synchronized motion. Bright, even studio lighting, crisp focus, and a fun, nostalgic photo booth aesthetic.";
            default: throw new IllegalArgumentException("Unsupported Seedance preset");
        }
    }

    private static String imageFor(Bitmap input) throws IOException {
        if (input == null || input.isRecycled()) throw new IllegalArgumentException("Invalid source photo");
        Bitmap readable = input, scaled = null;
        try {
            if (input.getConfig() == Bitmap.Config.HARDWARE) {
                readable = input.copy(Bitmap.Config.ARGB_8888, false);
                if (readable == null) throw new IOException("Cannot read source bitmap");
            }
            double scale = Math.min(1.0, 1280.0 / Math.max(readable.getWidth(), readable.getHeight()));
            scaled = Bitmap.createScaledBitmap(readable,
                    Math.max(1, (int) Math.round(readable.getWidth() * scale)),
                    Math.max(1, (int) Math.round(readable.getHeight() * scale)), true);
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            if (!scaled.compress(Bitmap.CompressFormat.JPEG, 92, bytes)) throw new IOException("Cannot encode source photo");
            if (bytes.size() > 2 * 1024 * 1024) throw new IOException("Encoded reference photo exceeds trial limit");
            return "data:image/jpeg;base64," + Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP);
        } finally {
            if (scaled != null && scaled != readable && scaled != input) scaled.recycle();
            if (readable != input) readable.recycle();
        }
    }

    private static final class Job implements Runnable {
        final Object owner;
        final VgmConnData data;
        final AIDelegate.Callback callback;
        final RequestCancellation cancellation;
        final Runnable finished;
        final Context context;
        String token;
        final Runnable cancelAction = this::cancel;
        final Runnable check = this::checkActive;
        volatile HttpURLConnection connection;
        volatile boolean cancelled;
        boolean terminal;
        long deadline;

        Job(Object owner, VgmConnData data, AIDelegate.Callback callback,
                RequestCancellation cancellation, Runnable finished, Context context) {
            this.owner = owner;
            this.data = data;
            this.callback = callback;
            this.cancellation = cancellation;
            this.finished = finished;
            this.context = context == null ? null : context.getApplicationContext();
        }

        synchronized void cancel() {
            if (terminal) return;
            cancelled = true;
            HttpURLConnection active = connection;
            // Disconnect off the UI thread. The shared remote job may still finish.
            if (active != null) new Thread(active::disconnect, "UN1CA-Seedance-cancel").start();
        }

        void checkActive() {
            if (cancelled || cancellation.isCanceled()) throw new CancellationException("Seedance request cancelled");
            if (SystemClock.elapsedRealtime() >= deadline) throw new DeadlineException();
        }

        @Override public void run() {
            AIDelegate.ResponseResult result = null;
            AIDelegate.Callback.RESULT_CODE code = AIDelegate.Callback.RESULT_CODE.ERROR;
            boolean slot = false;
            boolean stored = false;
            deadline = SystemClock.elapsedRealtime() + DEADLINE_MS;
            cancellation.attach(cancelAction);
            try {
                checkActive();
                token = loadToken();
                slot = SLOT.tryAcquire();
                if (!slot) throw new IOException("Another Seedance generation is already running");
                GenVideoRequestContent content = (GenVideoRequestContent) data.getRequestContent();
                List<Bitmap> images = content.getImages();
                if (images == null || images.isEmpty() || images.size() > 4)
                    throw new IllegalArgumentException("Seedance trial supports 1 to 4 reference photos");
                GenVideoOptions options = content.getOptions();
                Integer requested = options.getDurationSeconds();
                int seconds = requested == null ? 5 : requested;
                if (seconds == 3) seconds = 4; // Provider minimum; no longer clip than necessary.
                if (seconds < 4 || seconds > 30)
                    throw new IllegalArgumentException("Seedance trial supports 4 to 30 seconds (Gallery 3 seconds becomes 4)");
                String prompt = promptFor(content);
                JSONArray references = new JSONArray();
                for (Bitmap image : images) { checkActive(); references.put(imageFor(image)); }
                checkActive();
                data.transfer.prepare(check);
                JSONObject payload = buildPayload(prompt, seconds, options.getAspectRatio(), references);
                Log.i(TAG, "Submitting reference-image JSON to SinarCloud Seedance 2.5; seconds=" + seconds);
                // Never retry POST: an ambiguous network failure may already have created a billable job.
                JSONObject created = new JSONObject(post("/v1/videos", payload));
                String id = created.getString("id");
                if (!id.matches("[A-Za-z0-9_-]{1,200}")) throw new IOException("Invalid video job ID");
                Log.i(TAG, "Seedance job accepted; id=" + id + "; polling status");
                // Read the persisted public job; never assume referenceImages was accepted.
                verifyReferenceJob(new JSONObject(getStatus(id)), images.size());
                byte[] video = awaitVideo(id, created);
                checkActive();
                try (ByteArrayInputStream input = new ByteArrayInputStream(video)) {
                    result = data.transfer.receive(input);
                }
                synchronized (this) {
                    checkActive();
                    data.transfer.close(true);
                    stored = true;
                    terminal = true;
                    code = AIDelegate.Callback.RESULT_CODE.DONE;
                }
                Log.i(TAG, "Seedance MP4 validated and published by Photo Editor; bytes=" + video.length);
            } catch (Exception failure) {
                if (cancelled || cancellation.isCanceled() || failure instanceof CancellationException) {
                    code = AIDelegate.Callback.RESULT_CODE.CANCEL;
                } else if (failure instanceof DeadlineException || failure instanceof java.net.SocketTimeoutException) {
                    code = AIDelegate.Callback.RESULT_CODE.TIMEOUT;
                    result = AIDelegate.ResponseResult.makeError(AIDelegate.ERROR_TYPE.ERROR_TIMEOUT, "Seedance generation timed out", "SEEDANCE_TIMEOUT");
                } else {
                    String message = failure.getMessage();
                    if (message == null) message = failure.getClass().getSimpleName();
                    if (token != null) message = message.replace(token, "[redacted]");
                    message = message.replaceAll("hf_[A-Za-z0-9]+", "[redacted]");
                    if (message.length() > 400) message = message.substring(0, 400);
                    result = AIDelegate.ResponseResult.makeError(
                            failure instanceof IllegalArgumentException ? AIDelegate.ERROR_TYPE.ERROR_UNSUPPORTED_INPUT_CONTENTS : AIDelegate.ERROR_TYPE.ERROR_WRONG_RESPONSE,
                            message, "SEEDANCE_BACKEND");
                    Log.e(TAG, "Seedance generation failed: " + message);
                    showError(message);
                }
            } finally {
                synchronized (this) { terminal = true; }
                HttpURLConnection active = connection;
                if (active != null) active.disconnect();
                if (!stored) {
                    try { data.transfer.close(false); }
                    catch (Exception cleanup) { Log.e(TAG, "Output cleanup failed", cleanup); }
                }
                cancellation.detach(cancelAction);
                JOBS.remove(owner, this);
                if (slot) SLOT.release();
                try { finished.run(); }
                catch (Exception cleanup) { Log.e(TAG, "Request cleanup failed", cleanup); }
            }
            callback.onResponse(code, result);
        }

        HttpURLConnection open(String path) throws IOException {
            checkActive();
            HttpURLConnection opened = (HttpURLConnection) new URL(BASE + path).openConnection();
            connection = opened;
            opened.setConnectTimeout(20000);
            opened.setReadTimeout(30000);
            opened.setInstanceFollowRedirects(false);
            opened.setRequestProperty("User-Agent", "UN1CA-Seedance-Trial/1.0");
            if (token != null) opened.setRequestProperty("Authorization", "Bearer " + token);
            checkActive();
            return opened;
        }

        String loadToken() throws IOException {
            if (context == null) throw new IOException("Photo Editor context unavailable");
            java.io.File file = new java.io.File(context.getFilesDir(), "unica_seedance_api_key");
            if (!file.exists()) throw new IOException("Missing API key: place unica-seedance-api-key.txt in Download and reinstall the module");
            if (!file.isFile() || file.length() > 4096) throw new IOException("Invalid private SinarCloud token file");
            byte[] bytes = new byte[4097];
            int size = 0;
            try (InputStream input = new java.io.FileInputStream(file)) {
                int count;
                while (size < bytes.length && (count = input.read(bytes, size, bytes.length - size)) != -1) size += count;
            }
            String value = new String(bytes, 0, size, StandardCharsets.UTF_8).trim();
            if (!value.matches("[\\x21-\\x7E]{8,4096}")) throw new IOException("Invalid private SinarCloud token format");
            return value;
        }

        void showError(String message) {
            if (context == null) return;
            final String visible = "Seedance: " + message.substring(0, Math.min(message.length(), 160));
            new Handler(Looper.getMainLooper()).post(() -> Toast.makeText(context, visible, Toast.LENGTH_LONG).show());
        }

        void verifyStatus(HttpURLConnection opened) throws IOException {
            int status = opened.getResponseCode();
            if (status < 200 || status >= 300) {
                String reason = "check API access, credit balance or request format";
                InputStream error = opened.getErrorStream();
                if (error != null) {
                    try {
                        reason = providerError(new JSONObject(new String(readBounded(error, 16384), StandardCharsets.UTF_8)));
                    } catch (Exception ignored) { /* Never log a raw response body. */ }
                }
                throw new IOException("SinarCloud HTTP " + status + ": " + reason);
            }
        }

        String providerError(JSONObject state) {
            JSONObject error = state.optJSONObject("error");
            String message;
            if (error != null) {
                message = error.optString("code", "provider_error") + ": "
                        + error.optString("message", "No details supplied");
            } else message = state.optString("error", "No details supplied; check provider dashboard");
            if (token != null) message = message.replace(token, "[redacted]");
            message = message.replaceAll("(?i)Bearer\\s+[^\\s\"]+", "Bearer [redacted]");
            message = message.replaceAll("(?i)data:image/[^;\\s]+;base64,[A-Za-z0-9+/=_-]+", "[image redacted]");
            message = message.replace('\r', ' ').replace('\n', ' ');
            return message.substring(0, Math.min(message.length(), 1200));
        }

        String post(String path, JSONObject payload) throws Exception {
            HttpURLConnection opened = open(path);
            try {
                opened.setRequestMethod("POST");
                opened.setRequestProperty("Content-Type", "application/json");
                opened.setDoOutput(true);
                byte[] bytes = payload.toString().getBytes(StandardCharsets.UTF_8);
                opened.setFixedLengthStreamingMode(bytes.length);
                try (OutputStream output = opened.getOutputStream()) { output.write(bytes); }
                verifyStatus(opened);
                try (InputStream input = opened.getInputStream(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                    byte[] buffer = new byte[4096];
                    int length;
                    while ((length = input.read(buffer)) != -1) {
                        checkActive();
                        if (output.size() + length > 65536) throw new IOException("Oversized submission response");
                        output.write(buffer, 0, length);
                    }
                    return output.toString("UTF-8");
                }
            } finally { opened.disconnect(); connection = null; }
        }

        String getStatus(String id) throws Exception {
            HttpURLConnection opened = open("/v1/videos/" + id);
            try {
                verifyStatus(opened);
                return new String(readBounded(opened.getInputStream(), 65536), StandardCharsets.UTF_8);
            } finally { opened.disconnect(); connection = null; }
        }

        byte[] readBounded(InputStream input, int maximum) throws IOException {
            try (InputStream source = input; ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[16384];
                int length;
                while ((length = source.read(buffer)) != -1) {
                    checkActive();
                    if (output.size() + length > maximum) throw new IOException("Seedance response exceeds size limit");
                    output.write(buffer, 0, length);
                }
                return output.toByteArray();
            }
        }

        byte[] awaitVideo(String id, JSONObject state) throws Exception {
            while (true) {
                checkActive();
                String status = state.optString("status", "");
                if ("completed".equals(status)) break;
                if ("failed".equals(status) || "cancelled".equals(status) || "canceled".equals(status)
                        || "expired".equals(status) || "error".equals(status))
                    throw new IOException("Seedance job " + status + ": " + providerError(state));
                if (!"queued".equals(status) && !"in_progress".equals(status) && !"processing".equals(status)
                        && !"pending".equals(status) && !"running".equals(status) && !"submitted".equals(status))
                    throw new IOException("Unknown Seedance job status; check provider contract");
                // Short sleeps keep cancellation responsive; no second generation is submitted.
                for (int n = 0; n < 12; n++) { checkActive(); Thread.sleep(250); }
                state = new JSONObject(getStatus(id));
            }
            HttpURLConnection opened = open("/v1/videos/" + id + "/content");
            try {
                verifyStatus(opened);
                byte[] video = readBounded(opened.getInputStream(), MAX_RESPONSE);
                if (video.length < 12 || video[4] != 'f' || video[5] != 't' || video[6] != 'y' || video[7] != 'p')
                    throw new IOException("Seedance returned invalid MP4 bytes");
                return video;
            } finally { opened.disconnect(); connection = null; }
        }
    }

    static JSONObject buildPayload(String prompt, int seconds, String aspect, JSONArray references) throws Exception {
        if (!"9:16".equals(aspect) && !"16:9".equals(aspect)) throw new IllegalArgumentException("Unsupported aspect ratio");
        if (references.length() < 1 || references.length() > 4) throw new IllegalArgumentException("Expected 1 to 4 photos");
        if (prompt == null || prompt.trim().isEmpty() || prompt.length() > 2000) throw new IllegalArgumentException("Prompt must contain 1 to 2000 characters");
        JSONObject payload = new JSONObject();
        payload.put("model", "bytedance/seedance-2.5");
        payload.put("prompt", prompt);
        payload.put("seconds", seconds);
        payload.put("aspectRatio", aspect);
        payload.put("resolution", "720p");
        payload.put("generateAudio", true);
        payload.put("referenceImages", references);
        return payload;
    }

    static void verifyReferenceJob(JSONObject state, int expectedImages) throws IOException {
        String mode = state.optString("image_mode", state.optString("imageMode", ""));
        int count = state.optInt("image_count", state.optInt("imageCount", -1));
        if (!"REFERENCE".equalsIgnoreCase(mode) || count != expectedImages)
            throw new IOException("Public API did not confirm reference-image mode/count. Check provider dashboard before retrying; job may still run and incur charges");
        Log.i(TAG, "Provider confirmed REFERENCE image mode; images=" + count);
    }

    private static final class DeadlineException extends RuntimeException {}
}
