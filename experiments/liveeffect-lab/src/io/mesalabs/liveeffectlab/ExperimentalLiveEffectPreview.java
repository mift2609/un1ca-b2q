// Copyright (c) 2026 Rezoss
// SPDX-License-Identifier: GPL-3.0-or-later
package io.mesalabs.liveeffectlab;

import android.content.Context;
import android.graphics.*;
import android.hardware.*;
import android.util.AttributeSet;
import android.view.View;
import java.io.File;

/** Clean-room layered parallax demonstration based on observed layered parallax behavior. */
final class ExperimentalLiveEffectPreview extends View implements SensorEventListener {
    static final class FrameGeometry {
        final RectF base;
        final RectF front;
        final long sequence;
        final float tiltX, tiltY;
        FrameGeometry(RectF base, RectF front, long sequence, float tiltX, float tiltY) {
            this.base = base; this.front = front; this.sequence = sequence;
            this.tiltX = tiltX; this.tiltY = tiltY;
        }
    }

    private final SensorManager sensors;
    private final Sensor sensor;
    private final Paint imagePaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float[] rotation = new float[9];
    private final float[] orientation = new float[3];
    private Bitmap background;
    private Bitmap subject;
    private float tiltX, tiltY;
    private boolean tracking;
    private long frameSequence;
    private volatile FrameGeometry currentFrame;
    private MaskDiagnosticView diagnostic;

    ExperimentalLiveEffectPreview(Context context) { this(context, null); }
    ExperimentalLiveEffectPreview(Context context, AttributeSet attrs) {
        super(context, attrs);
        sensors = (SensorManager)context.getSystemService(Context.SENSOR_SERVICE);
        Sensor candidate = sensors == null ? null : sensors.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR);
        if (candidate == null && sensors != null) candidate = sensors.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR);
        if (candidate == null && sensors != null) candidate = sensors.getDefaultSensor(Sensor.TYPE_GRAVITY);
        sensor = candidate;
        textPaint.setColor(Color.WHITE);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setShadowLayer(5f, 0f, 2f, Color.BLACK);
        setLayerType(View.LAYER_TYPE_HARDWARE, null);
    }

    void setDiagnostic(MaskDiagnosticView view) { diagnostic = view; }

    void loadLayers(File photoFile, File maskFile, Bitmap cleanPlate) throws Exception {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inPreferredConfig = Bitmap.Config.ARGB_8888;
        Bitmap photo = BitmapFactory.decodeFile(photoFile.getAbsolutePath(), options);
        Bitmap mask = BitmapFactory.decodeFile(maskFile.getAbsolutePath(), options);
        if (photo == null || mask == null ||
                (cleanPlate != null && (cleanPlate.getWidth() != photo.getWidth() ||
                        cleanPlate.getHeight() != photo.getHeight()))) {
            if (photo != null) photo.recycle();
            if (mask != null) mask.recycle();
            if (cleanPlate != null) cleanPlate.recycle();
            throw new IllegalArgumentException("Photo, mask, or clean background could not be decoded or aligned");
        }
        if (photo.getWidth() != mask.getWidth() || photo.getHeight() != mask.getHeight()) {
            photo.recycle(); mask.recycle();
            if (cleanPlate != null) cleanPlate.recycle();
            throw new IllegalArgumentException("Photo and mask dimensions must match exactly");
        }
        int width = mask.getWidth(), height = mask.getHeight();
        int[] pixels = new int[width * height];
        mask.getPixels(pixels, 0, width, 0, 0, width, height);
        for (int i = 0; i < pixels.length; i++) {
            int value = pixels[i];
            int alpha = (((value >> 16) & 255) * 54 + ((value >> 8) & 255) * 183 + (value & 255) * 19) >> 8;
            pixels[i] = Color.argb(alpha, 255, 255, 255);
        }
        mask.recycle();
        Bitmap alphaMask = Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888);
        Bitmap foreground = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        Canvas cutout = new Canvas(foreground);
        cutout.drawBitmap(photo, 0f, 0f, imagePaint);
        Paint maskPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        maskPaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
        cutout.drawBitmap(alphaMask, 0f, 0f, maskPaint);
        maskPaint.setXfermode(null);
        photo.recycle();
        synchronized (this) {
            if (background != null) background.recycle();
            if (subject != null) subject.recycle();
            // A clean plate prevents the original subject from remaining visible
            // beneath the independently moved foreground. Null keeps the synthetic
            // alignment sample usable, but is never used for the real-wallpaper proof.
            background = cleanPlate != null ? cleanPlate : BitmapFactory.decodeFile(photoFile.getAbsolutePath(), options);
            subject = foreground;
        }
        if (diagnostic != null) diagnostic.loadMask(alphaMask);
        else alphaMask.recycle();
        postInvalidateOnAnimation();
    }

    FrameGeometry currentFrame() { return currentFrame; }
    int sourceWidth() { synchronized (this) { return background == null ? 0 : background.getWidth(); } }
    int sourceHeight() { synchronized (this) { return background == null ? 0 : background.getHeight(); } }

    private FrameGeometry geometry(int width, int height, Bitmap photo) {
        // Keep the background plate covering the viewport at the full sensor range.
        float scale = Math.max(width / (float)photo.getWidth(), height / (float)photo.getHeight()) * 1.04f;
        float w = photo.getWidth() * scale, h = photo.getHeight() * scale;
        float left = (width - w) * 0.5f, top = (height - h) * 0.5f;
        float dx = tiltX * width * 0.035f, dy = tiltY * height * 0.035f;
        RectF base = new RectF(left + dx * 0.30f, top + dy * 0.30f,
                left + w + dx * 0.30f, top + h + dy * 0.30f);
        RectF front = new RectF(left - dx * 0.85f, top - dy * 0.85f,
                left + w - dx * 0.85f, top + h - dy * 0.85f);
        return new FrameGeometry(base, front, ++frameSequence, tiltX, tiltY);
    }

    void setTracking(boolean enabled) {
        if (tracking == enabled) return;
        tracking = enabled;
        if (sensors == null || sensor == null) return;
        if (enabled) sensors.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME);
        else sensors.unregisterListener(this, sensor);
    }

    @Override protected synchronized void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        Bitmap photo = background, cutout = subject;
        canvas.drawColor(Color.BLACK);
        if (photo == null || cutout == null || photo.isRecycled() || cutout.isRecycled()) {
            textPaint.setTextSize(18f * getResources().getDisplayMetrics().density);
            canvas.drawText("Import aligned photo + grayscale mask", getWidth() / 2f, getHeight() / 2f, textPaint);
            return;
        }
        FrameGeometry frame = geometry(getWidth(), getHeight(), photo);
        currentFrame = frame;
        canvas.drawBitmap(photo, null, frame.base, imagePaint);

        float density = getResources().getDisplayMetrics().density;
        textPaint.setTextSize(64f * density);
        textPaint.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        canvas.drawText(new java.text.SimpleDateFormat("h:mm", java.util.Locale.getDefault()).format(new java.util.Date()),
                getWidth() * 0.5f + frame.tiltX * getWidth() * 0.01925f,
                getHeight() * 0.30f + frame.tiltY * getHeight() * 0.01925f, textPaint);
        textPaint.setTextSize(15f * density);
        canvas.drawText(new java.text.SimpleDateFormat("EEE, MMM d", java.util.Locale.getDefault()).format(new java.util.Date()),
                getWidth() * 0.5f + frame.tiltX * getWidth() * 0.01925f,
                getHeight() * 0.34f + frame.tiltY * getHeight() * 0.01925f, textPaint);

        canvas.drawBitmap(cutout, null, frame.front, imagePaint);
        textPaint.setTextSize(12f * density);
        canvas.drawText("EXPERIMENTAL LIVE EFFECT", getWidth() * 0.5f, 22f * density, textPaint);
        if (diagnostic != null) diagnostic.postInvalidateOnAnimation();
        postInvalidateDelayed(500);
    }

    @Override public void onSensorChanged(SensorEvent event) {
        if (event == null || event.values == null) return;
        float targetX = 0f, targetY = 0f;
        if (event.sensor.getType() == Sensor.TYPE_GAME_ROTATION_VECTOR || event.sensor.getType() == Sensor.TYPE_ROTATION_VECTOR) {
            SensorManager.getRotationMatrixFromVector(rotation, event.values);
            SensorManager.getOrientation(rotation, orientation);
            targetX = clamp(orientation[2] / 0.55f);
            targetY = clamp(orientation[1] / 0.55f);
        } else if (event.values.length >= 2) {
            targetX = clamp(event.values[0] / 6f);
            targetY = clamp(event.values[1] / 6f);
        }
        tiltX += (targetX - tiltX) * 0.18f;
        tiltY += (targetY - tiltY) * 0.18f;
        postInvalidateOnAnimation();
    }
    @Override public void onAccuracyChanged(Sensor changed, int accuracy) { }
    void release() {
        setTracking(false);
        synchronized (this) {
            if (background != null) background.recycle();
            if (subject != null) subject.recycle();
            background = null; subject = null;
        }
        currentFrame = null;
    }
    private static float clamp(float value) { return Math.max(-1f, Math.min(1f, value)); }
}
