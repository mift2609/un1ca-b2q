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
public final class SeedanceVideoClient {
    private static final String TAG = "UN1CA_SEEDANCE";
    private static final String BASE = "https://ai.sinarcloud.com";
    private static final int MAX_RESPONSE = 96 * 1024 * 1024;
    private static final long DEADLINE_MS = 600000L;
    private static final ConcurrentHashMap<Object, Job> JOBS = new ConcurrentHashMap<>();
    private static final Semaphore SLOT = new Semaphore(1);

    private SeedanceVideoClient() {}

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
        String base = "Create a coherent short video using the supplied photograph as the visual reference. Keep the main subject recognizable. Begin the transformation immediately and maintain the requested visual style throughout the entire clip. ";
        if (style == null) throw new IllegalArgumentException("Missing video preset");
        switch (style) {
            case "retro_game": return base + "Transform the complete scene into a retro 16-bit pixel-art game: crisp square pixels, limited arcade palette, sprite-style subject animation, layered side-scrolling background and playful game-like movement. Avoid a photorealistic finish, text or logos.";
            case "diorama": return base + "Tiny world: transform the scene into a handcrafted miniature tabletop diorama. The subject becomes a detailed tiny figurine among miniature scenery, with pronounced tilt-shift shallow depth of field, toy-like materials and a slow camera orbit revealing the tiny world. Gentle miniature subject movement.";
            case "birthday": return base + "A lively birthday celebration around the subject: colorful confetti bursts and drifts, balloons gently float, warm party lights sparkle and the subject moves joyfully. Keep the celebration visible for the whole clip. No added lettering.";
            case "good_vibes": return base + "An upbeat, joyful cinematic moment: natural subject movement, warm golden lighting, gentle breeze and a smooth camera push with a relaxed happy mood. Preserve the photograph's overall appearance.";
            case "snap_cuts": return base + "A fast-cut montage of the SAME subject: alternate a wide view, a close-up and a playful angled composition with distinct quick cuts and snap zoom transitions. Energetic rhythmic editing, brief freeze-frame accents and consistent subject identity. Do not merely pan across one still image.";
            case "doodle_deco": return base + "Keep the photographed subject recognizable and overlay animated hand-drawn doodles: outlined stars, hearts, flowers, curved motion strokes and playful squiggles visibly draw themselves around the subject, bounce and sparkle. The subject moves subtly while the doodles continuously animate. No words.";
            case "collage": return base + "Turn the photo into a moving scrapbook collage: a recognizable cutout of the subject with white paper edges over layered torn colored paper, small overlapping photo cutouts, tape and stickers. Paper layers slide into place, bounce slightly and move with clear parallax. Maintain the paper-cut collage treatment, not a plain camera zoom.";
            case "photo_booth": return base + "A playful photo-booth strip featuring the same subject in three framed snapshots. Introduce the frames in sequence with brief camera-flash transitions, varied cheerful poses or expressions, then display the finished vertical strip. Stable identity, clean white photo borders, no lettering.";
            default: throw new IllegalArgumentException("Unsupported Seedance preset");
        }
    }

    private static String imageFor(Bitmap input, String aspect) throws IOException {
        if (input == null || input.isRecycled()) throw new IllegalArgumentException("Invalid source photo");
        double ratio;
        if ("9:16".equals(aspect)) ratio = 9.0 / 16.0;
        else if ("16:9".equals(aspect)) ratio = 16.0 / 9.0;
        else throw new IllegalArgumentException("Unsupported aspect ratio");
        Bitmap readable = input;
        Bitmap crop = null;
        Bitmap scaled = null;
        try {
            if (input.getConfig() == Bitmap.Config.HARDWARE) {
                readable = input.copy(Bitmap.Config.ARGB_8888, false);
                if (readable == null) throw new IOException("Cannot read source bitmap");
            }
            int width = readable.getWidth(), height = readable.getHeight();
            int cropWidth = width, cropHeight = height;
            if ((double) width / height > ratio) cropWidth = Math.max(1, (int) Math.round(height * ratio));
            else cropHeight = Math.max(1, (int) Math.round(width / ratio));
            crop = Bitmap.createBitmap(readable, (width - cropWidth) / 2,
                    (height - cropHeight) / 2, cropWidth, cropHeight);
            scaled = Bitmap.createScaledBitmap(crop, "9:16".equals(aspect) ? 720 : 1280,
                    "9:16".equals(aspect) ? 1280 : 720, true);
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            if (!scaled.compress(Bitmap.CompressFormat.JPEG, 92, bytes))
                throw new IOException("Cannot encode source photo");
            if (bytes.size() > 8 * 1024 * 1024) throw new IOException("Encoded photo too large");
            return "data:image/jpeg;base64," + Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP);
        } finally {
            if (scaled != null && scaled != crop && scaled != readable && scaled != input) scaled.recycle();
            if (crop != null && crop != readable && crop != input) crop.recycle();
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
                if (images == null || images.size() != 1)
                    throw new IllegalArgumentException("Seedance trial supports one photo at a time");
                GenVideoOptions options = content.getOptions();
                Integer requested = options.getDurationSeconds();
                int seconds = requested == null ? 5 : requested;
                if (seconds == 3) seconds = 4; // Provider minimum; no longer clip than necessary.
                if (seconds < 4 || seconds > 15)
                    throw new IllegalArgumentException("Seedance trial supports 4 to 15 seconds (Gallery 3 seconds becomes 4)");
                String prompt = promptFor(content);
                String image = imageFor(images.get(0), options.getAspectRatio());
                checkActive();
                data.transfer.prepare(check);
                JSONObject payload = buildPayload(prompt, seconds, options.getAspectRatio());
                Log.i(TAG, "Submitting one photo to SinarCloud Seedance 2.5; seconds=" + seconds);
                // Never retry POST: an ambiguous network failure may already have created a billable job.
                JSONObject created = new JSONObject(post("/v1/videos", payload, image));
                String id = created.getString("id");
                if (!id.matches("[A-Za-z0-9_-]{1,200}")) throw new IOException("Invalid video job ID");
                Log.i(TAG, "Seedance job accepted; id=" + id + "; polling status");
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

        String post(String path, JSONObject payload, String image) throws Exception {
            HttpURLConnection opened = open(path);
            try {
                opened.setRequestMethod("POST");
                String boundary = "UN1CA" + java.util.UUID.randomUUID().toString().replace("-", "");
                opened.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);
                opened.setDoOutput(true);
                byte[] bytes = multipart(payload, image, boundary);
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

    static JSONObject buildPayload(String prompt, int seconds, String aspect) throws Exception {
        JSONObject payload = new JSONObject();
        payload.put("model", "bytedance/seedance-2.5");
        payload.put("prompt", prompt);
        payload.put("seconds", Integer.toString(seconds));
        if (!"9:16".equals(aspect) && !"16:9".equals(aspect))
            throw new IllegalArgumentException("Unsupported aspect ratio");
        // Seedance 2.5 first-frame mode requires adaptive ratio. Do not send size:
        // gateways may translate fixed dimensions into a forbidden explicit ratio.
        // The prepared JPEG controls orientation; gateway pass-through is unverified.
        payload.put("ratio", "adaptive");
        payload.put("resolution", "720p");
        return payload;
    }

    static byte[] multipart(JSONObject payload, String image, String boundary) throws Exception {
        if (!boundary.matches("[A-Za-z0-9]{1,80}")) throw new IllegalArgumentException("Invalid boundary");
        String prefix = "data:image/jpeg;base64,";
        if (!image.startsWith(prefix)) throw new IllegalArgumentException("Expected a JPEG reference");
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        java.util.Iterator<String> keys = payload.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            String part = "--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + key
                    + "\"\r\n\r\n" + payload.getString(key) + "\r\n";
            body.write(part.getBytes(StandardCharsets.UTF_8));
        }
        String header = "--" + boundary + "\r\nContent-Disposition: form-data; name=\"input_reference\"; filename=\"reference.jpg\""
                + "\r\nContent-Type: image/jpeg\r\n\r\n";
        body.write(header.getBytes(StandardCharsets.UTF_8));
        body.write(Base64.decode(image.substring(prefix.length()), Base64.DEFAULT));
        body.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        return body.toByteArray();
    }

    private static final class DeadlineException extends RuntimeException {}
}
