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

/** Experimental single-image Wan backend. No Samsung credentials are forwarded. */
public final class WanVideoClient {
    private static final String TAG = "UN1CA_WAN";
    private static final String BASE = "https://prithivmlmods-wan2-2-fast.hf.space";
    private static final int MAX_RESPONSE = 32 * 1024 * 1024;
    private static final long DEADLINE_MS = 120000L;
    private static final ConcurrentHashMap<Object, Job> JOBS = new ConcurrentHashMap<>();
    private static final Semaphore SLOT = new Semaphore(1);
    private static final ConcurrentHashMap<Object, SamsungFirst> ROUTES = new ConcurrentHashMap<>();
    private static final Runnable DEFERRED_FINISH = () -> {};

    private WanVideoClient() {}

    public static AIDelegate.Callback samsungFirst(Object owner, VgmConnData data,
            AIDelegate.Callback callback, RequestCancellation cancellation, Runnable finished, Context context) {
        SamsungFirst route = new SamsungFirst(owner, data, callback, cancellation, finished, context);
        if (ROUTES.putIfAbsent(owner, route) != null)
            throw new IllegalStateException("Generation already active for this client");
        Log.i(TAG, "Samsung-first: starting original Samsung request");
        return route;
    }

    public static Runnable deferredFinish() { return DEFERRED_FINISH; }

    private static final class SamsungFirst implements AIDelegate.Callback {
        final Object owner;
        final VgmConnData data;
        final AIDelegate.Callback callback;
        final RequestCancellation cancellation;
        final Runnable finished;
        final Context context;
        final java.util.concurrent.atomic.AtomicBoolean samsungReturned = new java.util.concurrent.atomic.AtomicBoolean();
        final java.util.concurrent.atomic.AtomicBoolean delivered = new java.util.concurrent.atomic.AtomicBoolean();
        volatile boolean cancelled;

        SamsungFirst(Object owner, VgmConnData data, AIDelegate.Callback callback,
                RequestCancellation cancellation, Runnable finished, Context context) {
            this.owner = owner; this.data = data; this.callback = callback;
            this.cancellation = cancellation; this.finished = finished;
            this.context = context == null ? null : context.getApplicationContext();
        }

        @Override public void onResponse(AIDelegate.Callback.RESULT_CODE code, AIDelegate.ResponseResult result) {
            if (!samsungReturned.compareAndSet(false, true)) return;
            if (cancelled || cancellation.isCanceled() || code == AIDelegate.Callback.RESULT_CODE.CANCEL) {
                complete(AIDelegate.Callback.RESULT_CODE.CANCEL, null);
            } else if (code == AIDelegate.Callback.RESULT_CODE.DONE && result != null && !result.isError) {
                Log.i(TAG, "Samsung-first: Samsung succeeded; Wan not submitted");
                complete(code, result);
            } else {
                Log.i(TAG, "Samsung-first: Samsung failed (" + code + "); starting one Wan fallback");
                if (context != null) new Handler(Looper.getMainLooper()).post(() ->
                        Toast.makeText(context, "Samsung generation failed. Trying Wan…", Toast.LENGTH_SHORT).show());
                try {
                    if (!tryStart(owner, data, this::complete, cancellation, DEFERRED_FINISH, context))
                        complete(code, result);
                    if (cancelled) WanVideoClient.cancel(owner);
                } catch (RuntimeException error) {
                    complete(AIDelegate.Callback.RESULT_CODE.ERROR,
                            AIDelegate.ResponseResult.makeError(AIDelegate.ERROR_TYPE.ERROR_WRONG_RESPONSE,
                                    "Cannot start Wan fallback", "WAN_START"));
                }
            }
        }

        void complete(AIDelegate.Callback.RESULT_CODE code, AIDelegate.ResponseResult result) {
            if (!delivered.compareAndSet(false, true)) return;
            ROUTES.remove(owner, this);
            if (cancelled || cancellation.isCanceled()) {
                code = AIDelegate.Callback.RESULT_CODE.CANCEL;
                result = null;
            }
            try { finished.run(); }
            finally { callback.onResponse(code, result); }
        }
    }

    public static boolean tryStart(Object owner, VgmConnData data,
            AIDelegate.Callback callback, RequestCancellation cancellation, Runnable finished) {
        return tryStart(owner, data, callback, cancellation, finished, null);
    }

    public static boolean tryStart(Object owner, VgmConnData data,
            AIDelegate.Callback callback, RequestCancellation cancellation, Runnable finished, Context context) {
        if (!(data.getRequestContent() instanceof GenVideoRequestContent)) return false;
        Job job = new Job(owner, data, callback, cancellation, finished, context);
        if (JOBS.putIfAbsent(owner, job) != null) {
            throw new IllegalStateException("Wan request already active for this client");
        }
        new Thread(job, "UN1CA-Wan-request").start();
        return true;
    }

    public static void cancel(Object owner) {
        SamsungFirst route = ROUTES.get(owner);
        if (route != null) route.cancelled = true;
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
            default: throw new IllegalArgumentException("Unsupported Wan preset");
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
            double scale = Math.min(1.0, 1280.0 / Math.max(cropWidth, cropHeight));
            scaled = Bitmap.createScaledBitmap(crop, Math.max(1, (int) Math.round(cropWidth * scale)),
                    Math.max(1, (int) Math.round(cropHeight * scale)), true);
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
            if (active != null) new Thread(active::disconnect, "UN1CA-Wan-cancel").start();
        }

        void checkActive() {
            if (cancelled || cancellation.isCanceled()) throw new CancellationException("Wan request cancelled");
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
                if (!slot) throw new IOException("Another Wan generation is already running");
                GenVideoRequestContent content = (GenVideoRequestContent) data.getRequestContent();
                List<Bitmap> images = content.getImages();
                if (images == null || images.size() != 1)
                    throw new IllegalArgumentException("Wan trial supports one photo at a time");
                GenVideoOptions options = content.getOptions();
                Integer requested = options.getDurationSeconds();
                int seconds = requested == null ? 5 : requested;
                if (seconds < 3 || seconds > 5)
                    throw new IllegalArgumentException("Wan trial supports 3 to 5 seconds");
                String prompt = promptFor(content);
                String image = imageFor(images.get(0), options.getAspectRatio());
                checkActive();
                data.transfer.prepare(check);
                JSONObject payload = new JSONObject();
                payload.put("image_b64", image);
                payload.put("prompt", prompt);
                payload.put("steps", 4);
                payload.put("negative_prompt", "blurry, distorted, text, watermark, camera shake");
                payload.put("duration_seconds", seconds);
                payload.put("guidance_scale", 1.0);
                payload.put("guidance_scale_2", 1.0);
                payload.put("seed", 42);
                payload.put("randomize_seed", true);
                Log.i(TAG, "Submitting one photo to public Wan Space; seconds=" + seconds + "; authenticated=" + (token != null));
                String event = new JSONObject(post("/gradio_api/call/v2/generate_video", payload)).getString("event_id");
                if (!event.matches("[a-fA-F0-9]{32}")) throw new IOException("Invalid generation event ID");
                byte[] video = awaitVideo(event);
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
                Log.i(TAG, "Wan MP4 validated and published by Photo Editor; bytes=" + video.length);
            } catch (Exception failure) {
                if (cancelled || cancellation.isCanceled() || failure instanceof CancellationException) {
                    code = AIDelegate.Callback.RESULT_CODE.CANCEL;
                } else if (failure instanceof DeadlineException || failure instanceof java.net.SocketTimeoutException) {
                    code = AIDelegate.Callback.RESULT_CODE.TIMEOUT;
                    result = AIDelegate.ResponseResult.makeError(AIDelegate.ERROR_TYPE.ERROR_TIMEOUT, "Wan generation timed out", "WAN_TIMEOUT");
                } else {
                    String message = failure.getMessage();
                    if (message == null) message = failure.getClass().getSimpleName();
                    if (token != null) message = message.replace(token, "[redacted]");
                    message = message.replaceAll("hf_[A-Za-z0-9]+", "[redacted]");
                    if (message.length() > 400) message = message.substring(0, 400);
                    result = AIDelegate.ResponseResult.makeError(
                            failure instanceof IllegalArgumentException ? AIDelegate.ERROR_TYPE.ERROR_UNSUPPORTED_INPUT_CONTENTS : AIDelegate.ERROR_TYPE.ERROR_WRONG_RESPONSE,
                            message, "WAN_BACKEND");
                    Log.e(TAG, "Wan generation failed: " + message);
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
            opened.setRequestProperty("User-Agent", "UN1CA-Wan-Trial/1.0");
            if (token != null) opened.setRequestProperty("Authorization", "Bearer " + token);
            checkActive();
            return opened;
        }

        String loadToken() throws IOException {
            if (context == null) return null;
            java.io.File file = new java.io.File(context.getFilesDir(), "unica_wan_hf_token");
            if (!file.exists()) return null;
            if (!file.isFile() || file.length() > 512) throw new IOException("Invalid private Hugging Face token file");
            byte[] bytes = new byte[513];
            int size = 0;
            try (InputStream input = new java.io.FileInputStream(file)) {
                int count;
                while (size < bytes.length && (count = input.read(bytes, size, bytes.length - size)) != -1) size += count;
            }
            String value = new String(bytes, 0, size, StandardCharsets.UTF_8).trim();
            if (!value.matches("hf_[A-Za-z0-9]{10,200}")) throw new IOException("Invalid private Hugging Face token format");
            return value;
        }

        void showError(String message) {
            if (context == null) return;
            final String visible;
            String lower = message.toLowerCase(java.util.Locale.ROOT);
            if (lower.contains("quota") || lower.contains("runs limit")) {
                visible = token == null ? "Wan: anonymous free quota exhausted. Add a Hugging Face token or wait for quota reset."
                        : "Wan: your Hugging Face free quota is exhausted. Wait for quota reset.";
            } else if (message.contains("HTTP 401") || message.contains("HTTP 403")) {
                visible = "Wan: authentication or access rejected. Check your Hugging Face token.";
            } else visible = "Wan: " + message.substring(0, Math.min(message.length(), 160));
            new Handler(Looper.getMainLooper()).post(() -> Toast.makeText(context, visible, Toast.LENGTH_LONG).show());
        }

        void verifyStatus(HttpURLConnection opened) throws IOException {
            int status = opened.getResponseCode();
            if (status != 200) throw new IOException("Wan Space HTTP " + status + "; service, quota or login may be unavailable");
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

        byte[] awaitVideo(String eventId) throws Exception {
            HttpURLConnection opened = open("/gradio_api/call/generate_video/" + eventId);
            try {
                verifyStatus(opened);
                String type = "";
                int total = 0;
                try (BufferedReader reader = new BufferedReader(new InputStreamReader(opened.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = boundedLine(reader)) != null) {
                        checkActive();
                        total += line.length();
                        if (total > MAX_RESPONSE) throw new IOException("Wan response exceeds size limit");
                        if (line.startsWith("event:")) type = line.substring(6).trim();
                        else if (line.startsWith("data:")) {
                            String json = line.substring(5).trim();
                            if ("error".equals(type)) throw new IOException("Wan Space error: " + json.substring(0, Math.min(json.length(), 350)));
                            if ("complete".equals(type)) {
                                JSONObject result = json.startsWith("[") ? new JSONArray(json).getJSONObject(0) : new JSONObject(json);
                                String video = result.getString("video");
                                String prefix = "data:video/mp4;base64,";
                                if (!video.startsWith(prefix)) throw new IOException("Wan returned an unexpected video format");
                                byte[] decoded = Base64.decode(video.substring(prefix.length()), Base64.DEFAULT);
                                if (decoded.length < 12 || decoded[4] != 'f' || decoded[5] != 't' || decoded[6] != 'y' || decoded[7] != 'p')
                                    throw new IOException("Wan returned invalid MP4 bytes");
                                return decoded;
                            }
                        }
                    }
                }
                throw new IOException("Wan stream ended without a video");
            } finally { opened.disconnect(); connection = null; }
        }

        String boundedLine(BufferedReader reader) throws IOException {
            StringBuilder line = new StringBuilder();
            int ch;
            while ((ch = reader.read()) != -1) {
                if (ch == '\n') return line.toString();
                if (ch != '\r') line.append((char) ch);
                if (line.length() > MAX_RESPONSE) throw new IOException("Oversized Wan stream event");
                if ((line.length() & 16383) == 0) checkActive();
            }
            return line.length() == 0 ? null : line.toString();
        }
    }

    private static final class DeadlineException extends RuntimeException {}
}
