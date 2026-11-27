// Copyright (c) 2026 Rezoss
// SPDX-License-Identifier: GPL-3.0-or-later
package io.mesalabs.depthwall;

import android.app.Activity;
import android.app.WallpaperManager;
import android.content.ComponentName;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.ImageDecoder;
import android.net.Uri;
import android.opengl.GLSurfaceView;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

/** Pick photo -> on-device depth (HTP V73) -> tilt preview -> set as live wallpaper. */
public final class DepthActivity extends Activity {
    private static final String TAG = "DepthWall";
    private static final int REQ_PICK = 1;
    private static final int MAX_EDGE = 2560;
    /** Debug: adb shell am start -n io.mesalabs.depthwall/.DepthActivity --es process_file files/in.jpg */
    private static final String EXTRA_PROCESS_FILE = "process_file";

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private GLSurfaceView preview;
    private PreviewRenderer previewRenderer;
    private TiltSensor tilt;
    private TextView status;
    private float strength;
    private float touchX, touchY, dragX, dragY;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        tilt = new TiltSensor(this);
        strength = DepthStore.settings(this).strength;

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setFitsSystemWindows(true);
        preview = new GLSurfaceView(this);
        preview.setEGLContextClientVersion(3);
        preview.setEGLConfigChooser(8, 8, 8, 8, 16, 0);
        previewRenderer = new PreviewRenderer();
        preview.setRenderer(previewRenderer);
        preview.setOnTouchListener((v, e) -> {
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) { touchX = e.getX(); touchY = e.getY(); }
            else if (e.getActionMasked() == MotionEvent.ACTION_MOVE) {
                dragX = clamp((e.getX() - touchX) / (v.getWidth() * 0.35f));
                dragY = clamp((e.getY() - touchY) / (v.getHeight() * 0.35f));
            } else if (e.getActionMasked() == MotionEvent.ACTION_UP || e.getActionMasked() == MotionEvent.ACTION_CANCEL) {
                dragX = dragY = 0f;
            }
            return true;
        });
        root.addView(preview, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        status = new TextView(this);
        status.setPadding(32, 16, 32, 8);
        status.setText(tilt.available() ? "Pick a photo to start. Tilt the phone or drag the preview."
                : "Pick a photo to start. No rotation sensor: drag the preview.");
        root.addView(status);

        TextView label = new TextView(this);
        label.setPadding(32, 8, 32, 0);
        label.setText("Depth strength");
        root.addView(label);
        SeekBar seek = new SeekBar(this);
        seek.setMax(100);
        seek.setProgress(Math.round(strength * 100));
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean user) {
                strength = p / 100f;
                preview.queueEvent(() -> previewRenderer.renderer.setStrength(strength));
            }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) {
                try { DepthStore.putStrength(DepthActivity.this, strength); } catch (IOException e) { Log.w(TAG, e); }
            }
        });
        root.addView(seek);

        LinearLayout buttons = new LinearLayout(this);
        buttons.setGravity(Gravity.CENTER);
        buttons.setPadding(16, 8, 16, 24);
        Button pick = new Button(this);
        pick.setText("Pick photo");
        pick.setOnClickListener(v -> {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*");
            startActivityForResult(i, REQ_PICK);
        });
        Button set = new Button(this);
        set.setText("Set wallpaper");
        set.setOnClickListener(v -> setWallpaper());
        buttons.addView(pick, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        buttons.addView(set, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(buttons);
        setContentView(root);

        // Show the current wallpaper content, if any.
        worker.execute(() -> {
            DepthStore.Content c = DepthStore.load(this);
            if (c != null) preview.queueEvent(() -> previewRenderer.show(c));
        });
        handleDebugIntent(getIntent());
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        handleDebugIntent(intent);
    }

    private void handleDebugIntent(Intent intent) {
        String rel = intent == null ? null : intent.getStringExtra(EXTRA_PROCESS_FILE);
        if (rel == null) return;
        File f = new File(getFilesDir().getParentFile(), rel);
        process(Uri.fromFile(f));
    }

    @Override protected void onResume() {
        super.onResume();
        preview.onResume();
        tilt.start();
    }

    @Override protected void onPause() {
        tilt.stop();
        preview.onPause();
        super.onPause();
    }

    @Override protected void onDestroy() {
        worker.shutdown();
        super.onDestroy();
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_PICK && res == RESULT_OK && data != null && data.getData() != null) process(data.getData());
    }

    private void process(Uri uri) {
        status.setText("Estimating depth…");
        worker.execute(() -> {
            try {
                long t0 = SystemClock.elapsedRealtime();
                Bitmap photo = decode(uri);
                long t1 = SystemClock.elapsedRealtime();
                DepthEngine engine = DepthEngine.get(this);
                long t2 = SystemClock.elapsedRealtime();
                float[] raw = engine.infer(photo);
                long t3 = SystemClock.elapsedRealtime();
                float[] depth = DepthMap.prepare(raw, DepthEngine.SIZE, DepthEngine.SIZE);
                float focus = DepthMap.focus(depth);
                DepthStore.save(this, photo, depth, DepthEngine.SIZE, DepthEngine.SIZE, focus);
                writeDebugDepthPng(depth);
                long t4 = SystemClock.elapsedRealtime();
                String msg = String.format(Locale.US,
                        "Depth ready %dx%d. decode %d ms, engine init %d ms, inference %d ms, post+save %d ms\n%s",
                        photo.getWidth(), photo.getHeight(), t1 - t0, t2 - t1, t3 - t2, t4 - t3, engine.info);
                Log.i(TAG, msg);
                DepthStore.Content c = new DepthStore.Content();
                c.photo = photo; c.depth = depth; c.depthW = c.depthH = DepthEngine.SIZE; c.focus = focus;
                preview.queueEvent(() -> previewRenderer.show(c));
                runOnUiThread(() -> status.setText(msg));
            } catch (Throwable t) {
                Log.e(TAG, "depth failed", t);
                runOnUiThread(() -> status.setText("Failed: " + t));
            }
        });
    }

    private Bitmap decode(Uri uri) throws IOException {
        ImageDecoder.Source src = "file".equals(uri.getScheme())
                ? ImageDecoder.createSource(new File(uri.getPath()))
                : ImageDecoder.createSource(getContentResolver(), uri);
        return ImageDecoder.decodeBitmap(src, (decoder, info, s) -> {
            decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
            int w = info.getSize().getWidth(), h = info.getSize().getHeight();
            float scale = Math.min(1f, MAX_EDGE / (float) Math.max(w, h));
            if (scale < 1f) decoder.setTargetSize(Math.round(w * scale), Math.round(h * scale));
        });
    }

    private void writeDebugDepthPng(float[] d) {
        int n = DepthEngine.SIZE;
        int[] px = new int[n * n];
        for (int i = 0; i < px.length; i++) { int g = Math.round(d[i] * 255f); px[i] = 0xff000000 | g << 16 | g << 8 | g; }
        Bitmap b = Bitmap.createBitmap(px, n, n, Bitmap.Config.ARGB_8888);
        try (FileOutputStream os = new FileOutputStream(new File(getFilesDir(), "wall/depth-preview.png"))) {
            b.compress(Bitmap.CompressFormat.PNG, 100, os);
        } catch (IOException e) { Log.w(TAG, e); }
    }

    private void setWallpaper() {
        if (DepthStore.load(this) == null) { status.setText("Pick a photo first."); return; }
        try { DepthStore.putStrength(this, strength); } catch (IOException e) { Log.w(TAG, e); }
        Intent i = new Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER)
                .putExtra(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,
                        new ComponentName(this, DepthWallpaperService.class));
        try { startActivity(i); }
        catch (Exception e) { startActivity(new Intent(WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER)); }
    }

    private static float clamp(float v) { return v < -1f ? -1f : (v > 1f ? 1f : v); }

    /** GLSurfaceView adapter around the shared renderer. */
    private final class PreviewRenderer implements GLSurfaceView.Renderer {
        final DepthMeshRenderer renderer = new DepthMeshRenderer();
        private DepthStore.Content pending;
        private float sx, sy;

        void show(DepthStore.Content c) { pending = c; } // called on the GL thread

        @Override public void onSurfaceCreated(GL10 unused, EGLConfig cfg) {
            renderer.init();
            renderer.setStrength(strength);
            if (pending == null) {
                DepthStore.Content c = DepthStore.load(DepthActivity.this);
                if (c != null) pending = c;
            }
        }

        @Override public void onSurfaceChanged(GL10 unused, int w, int h) { renderer.setViewport(w, h); }

        @Override public void onDrawFrame(GL10 unused) {
            if (pending != null) {
                renderer.setContent(pending.photo, pending.depth, pending.depthW, pending.depthH, pending.focus);
                pending = null;
            }
            float tx = clamp(tilt.x() + dragX), ty = clamp(tilt.y() + dragY);
            sx += (tx - sx) * 0.2f; sy += (ty - sy) * 0.2f;
            renderer.draw(sx, sy);
        }
    }
}
