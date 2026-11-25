// Copyright (c) 2026 Rezoss
// SPDX-License-Identifier: GPL-3.0-or-later
package io.mesalabs.liveeffectlab;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RectF;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import android.service.wallpaper.WallpaperService;
import android.util.Log;
import android.view.SurfaceHolder;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.security.MessageDigest;
import java.util.Locale;

/** Isolated lockscreen wallpaper test. It never hooks or replaces Samsung wallpaper renderers. */
public final class ExperimentalLiveEffectWallpaperService extends WallpaperService {
    private static final String TAG = "ExperimentalLiveEffect";
    private static final long MIN_FRAME_INTERVAL_MS = 66L;
    private static final String PHOTO_SHA = "e79ee7392ae787bc9a3c2c13d0ed1494d687aa6993b7d40b06252d0a5a118fb0";
    private static final String MASK_SHA = "1eff08da0f079e9a92dadab2e738931972dc1348138cd5da9137388350ac3a0c";

    @Override public Engine onCreateEngine() {
        Log.i(TAG, "onCreateEngine");
        return new ParallaxEngine();
    }

    private final class ParallaxEngine extends Engine implements SensorEventListener {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final SensorManager sensors = (SensorManager) getSystemService(SENSOR_SERVICE);
        private final Sensor sensor = sensors == null ? null : firstSensor(sensors);
        private final float[] matrix = new float[9];
        private final float[] orientation = new float[3];
        private final HandlerThread renderThread = new HandlerThread("ExperimentalLiveEffectRenderer");
        private final Handler renderHandler;
        private Bitmap background, foreground;
        private volatile float tiltX, tiltY, targetX, targetY;
        private volatile int width, height;
        private volatile boolean visible;
        private boolean firstFrameLogged;
        private boolean frameScheduled;
        private long lastFrameAt;
        private int frameCount;
        private final Runnable frameRunnable = () -> {
            synchronized (ParallaxEngine.this) { frameScheduled = false; }
            if (!visible) return;
            long now = SystemClock.uptimeMillis();
            lastFrameAt = now;
            drawFrame();
        };

        ParallaxEngine() {
            setOffsetNotificationsEnabled(false);
            renderThread.start();
            renderHandler = new Handler(renderThread.getLooper());
            renderHandler.post(() -> {
                loadLayers();
                scheduleFrame();
            });
        }

        private void loadLayers() {
            try {
                File photoFile = new File(getFilesDir(), "photo.png");
                File maskFile = new File(getFilesDir(), "subject.png");
                if (!PHOTO_SHA.equals(sha256(photoFile)) || !MASK_SHA.equals(sha256(maskFile)))
                    throw new IllegalStateException("Import the verified test photo and its aligned mask in Experimental Live Effect Lab first");
                BitmapFactory.Options options = new BitmapFactory.Options();
                options.inPreferredConfig = Bitmap.Config.ARGB_8888;
                Bitmap photo = BitmapFactory.decodeFile(photoFile.getAbsolutePath(), options);
                Bitmap mask = BitmapFactory.decodeFile(maskFile.getAbsolutePath(), options);
                if (photo == null || mask == null || photo.getWidth() != mask.getWidth() || photo.getHeight() != mask.getHeight())
                    throw new IllegalStateException("Photo and subject mask must decode at matching dimensions");
                try (InputStream input = getAssets().open("experimental-live-effect/clean-background.png")) {
                    background = BitmapFactory.decodeStream(input, null, options);
                }
                if (background == null || background.getWidth() != photo.getWidth() || background.getHeight() != photo.getHeight())
                    throw new IllegalStateException("Verified clean background dimensions do not match the photo");
                int w = mask.getWidth(), h = mask.getHeight();
                int[] pixels = new int[w * h];
                mask.getPixels(pixels, 0, w, 0, 0, w, h);
                for (int i = 0; i < pixels.length; i++) {
                    int value = pixels[i];
                    int alpha = (((value >>> 16) & 255) * 54 + ((value >>> 8) & 255) * 183 + (value & 255) * 19) >>> 8;
                    pixels[i] = Color.argb(alpha, 255, 255, 255);
                }
                mask.recycle();
                Bitmap alphaMask = Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888);
                foreground = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                Canvas cutout = new Canvas(foreground);
                cutout.drawBitmap(photo, 0f, 0f, paint);
                Paint maskPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
                maskPaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
                cutout.drawBitmap(alphaMask, 0f, 0f, maskPaint);
                photo.recycle();
                alphaMask.recycle();
                Log.i(TAG, "Verified clean plate and matching cutout loaded");
            } catch (Throwable error) {
                Log.e(TAG, "Test wallpaper unavailable", error);
                recycleLayers();
            }
        }

        @Override public void onVisibilityChanged(boolean isVisible) {
            visible = isVisible;
            Log.i(TAG, "onVisibilityChanged visible=" + isVisible + " surface=" + width + "x" + height);
            if (sensors != null && sensor != null) {
                if (visible) sensors.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME);
                else sensors.unregisterListener(this);
            }
            if (visible) scheduleFrame();
            else cancelScheduledFrame();
        }

        @Override public void onSurfaceCreated(SurfaceHolder holder) {
            super.onSurfaceCreated(holder);
            Log.i(TAG, "onSurfaceCreated valid=" + holder.getSurface().isValid());
        }

        @Override public void onSurfaceChanged(SurfaceHolder holder, int format, int newWidth, int newHeight) {
            super.onSurfaceChanged(holder, format, newWidth, newHeight);
            width = newWidth;
            height = newHeight;
            Log.i(TAG, "onSurfaceChanged=" + width + "x" + height + " visible=" + visible);
            scheduleFrame();
        }

        @Override public void onSurfaceRedrawNeeded(SurfaceHolder holder) { scheduleFrame(); }

        @Override public void onSurfaceDestroyed(SurfaceHolder holder) {
            width = 0;
            height = 0;
            cancelScheduledFrame();
            super.onSurfaceDestroyed(holder);
        }

        @Override public void onDestroy() {
            visible = false;
            if (sensors != null) sensors.unregisterListener(this);
            cancelScheduledFrame();
            renderHandler.post(() -> {
                recycleLayers();
                renderThread.quitSafely();
            });
            super.onDestroy();
        }

        @Override public void onSensorChanged(SensorEvent event) {
            if (event == null || event.values == null) return;
            float targetX = 0f, targetY = 0f;
            int type = event.sensor.getType();
            if (type == Sensor.TYPE_GAME_ROTATION_VECTOR || type == Sensor.TYPE_ROTATION_VECTOR) {
                SensorManager.getRotationMatrixFromVector(matrix, event.values);
                SensorManager.getOrientation(matrix, orientation);
                targetX = clamp(orientation[2] / .55f);
                targetY = clamp(orientation[1] / .55f);
            } else if (event.values.length >= 2) {
                targetX = clamp(event.values[0] / 6f);
                targetY = clamp(event.values[1] / 6f);
            }
            this.targetX = targetX;
            this.targetY = targetY;
            scheduleFrame();
        }

        @Override public void onAccuracyChanged(Sensor changed, int accuracy) { }

        private void drawFrame() {
            if (!visible || width <= 0 || height <= 0) return;
            SurfaceHolder holder = getSurfaceHolder();
            Canvas canvas = null;
            boolean posted = false;
            boolean composed = false;
            long startedAt = SystemClock.elapsedRealtime();
            try {
                canvas = holder.lockCanvas();
                if (canvas == null) {
                    if (!firstFrameLogged) Log.w(TAG, "lockCanvas returned null");
                    return;
                }
                canvas.drawColor(Color.BLACK);
                if (background == null || foreground == null) {
                    if (!firstFrameLogged) Log.e(TAG, "first frame has missing image layers");
                    return;
                }
                float scale = Math.max(width / (float) background.getWidth(), height / (float) background.getHeight()) * 1.04f;
                float w = background.getWidth() * scale, h = background.getHeight() * scale;
                float left = (width - w) * .5f, top = (height - h) * .5f;
                float dx = tiltX * width * .035f, dy = tiltY * height * .035f;
                RectF base = new RectF(left + dx * .30f, top + dy * .30f, left + w + dx * .30f, top + h + dy * .30f);
                RectF front = new RectF(left - dx * .85f, top - dy * .85f, left + w - dx * .85f, top + h - dy * .85f);
                canvas.drawBitmap(background, null, base, paint);
                canvas.drawBitmap(foreground, null, front, paint);
                composed = true;
                tiltX += (targetX - tiltX) * .18f;
                tiltY += (targetY - tiltY) * .18f;
                holder.unlockCanvasAndPost(canvas);
                canvas = null;
                posted = true;
            } catch (Throwable error) {
                Log.w(TAG, "Wallpaper frame failed", error);
            } finally {
                if (canvas != null) {
                    try {
                        holder.unlockCanvasAndPost(canvas);
                        posted = true;
                    } catch (Throwable error) {
                        Log.w(TAG, "Canvas post failed", error);
                    }
                }
            }
            if (posted && composed) {
                long duration = SystemClock.elapsedRealtime() - startedAt;
                frameCount++;
                if (!firstFrameLogged) {
                    firstFrameLogged = true;
                    Log.i(TAG, "first frame posted at " + width + "x" + height + " in " + duration + "ms");
                } else if (frameCount % 30 == 0) {
                    Log.i(TAG, "rendered " + frameCount + " frames; last=" + duration + "ms");
                }
            }
        }

        private void scheduleFrame() {
            if (!visible || width <= 0 || height <= 0 || renderHandler == null) return;
            synchronized (this) {
                if (frameScheduled) return;
                frameScheduled = true;
                long elapsed = SystemClock.uptimeMillis() - lastFrameAt;
                long delay = Math.max(0L, MIN_FRAME_INTERVAL_MS - elapsed);
                if (!renderHandler.postDelayed(frameRunnable, delay)) frameScheduled = false;
            }
        }

        private void cancelScheduledFrame() {
            synchronized (this) {
                if (!frameScheduled || renderHandler == null) return;
                renderHandler.removeCallbacks(frameRunnable);
                frameScheduled = false;
            }
        }

        private void recycleLayers() {
            if (background != null) background.recycle();
            if (foreground != null) foreground.recycle();
            background = null;
            foreground = null;
        }
    }

    private static Sensor firstSensor(SensorManager manager) {
        Sensor sensor = manager.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR);
        if (sensor == null) sensor = manager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR);
        if (sensor == null) sensor = manager.getDefaultSensor(Sensor.TYPE_GRAVITY);
        return sensor;
    }

    private static String sha256(File file) throws Exception {
        if (!file.isFile()) return "";
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (InputStream input = new FileInputStream(file)) {
            byte[] buffer = new byte[16384];
            int count;
            while ((count = input.read(buffer)) != -1) digest.update(buffer, 0, count);
        }
        StringBuilder result = new StringBuilder(64);
        for (byte value : digest.digest()) result.append(String.format(Locale.ROOT, "%02x", value & 255));
        return result.toString();
    }

    private static float clamp(float value) { return Math.max(-1f, Math.min(1f, value)); }
}
