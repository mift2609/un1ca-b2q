// Copyright (c) 2026 Rezoss
// SPDX-License-Identifier: GPL-3.0-or-later
package io.mesalabs.liveeffectlab;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.hardware.*;
import android.net.Uri;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.lang.reflect.*;
import java.nio.*;
import java.security.MessageDigest;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;

public final class LabActivity extends Activity implements SurfaceHolder.Callback {
    private static final int PHOTO = 10, MASK = 11, SCENE = 12;
    private static final String REAL_WALLPAPER_SHA256 = "5aad1ea4112b9f75d1bd1cc44528041be9249c3c03d95ed5ba23d5c54e34826f";
    private static final String REAL_MASK_SHA256 = "2d8412d4eca6b68bb36a809b222acfc3765777a30b81928f522e9879a040e3f4";
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final AtomicLong frames = new AtomicLong();
    private final StringBuilder diagnostics = new StringBuilder();
    private TextView status, maskStatus, frameStatus, clock;
    private MaskDiagnosticView maskDiagnostic;
    private SurfaceView surface;
    private ExperimentalLiveEffectPreview experimentalPreview;
    private Messenger generator;
    private boolean bound, generating, importing, foreground, ready;
    private boolean useMask, alignmentSample;
    private Object renderer;
    private ByteBuffer loadedScene;
    private float gain = 2.5f, movement = .1f;
    private final Messenger receiver = new Messenger(new Handler(Looper.getMainLooper(), message -> {
        if (message.what != 2) return false;
        generating = false; main.removeCallbacks(this.timeout);
        Bundle data = message.getData(); log(data.getString("status", "No status"));
        if (data.getBoolean("success")) loadScene(new File(getFilesDir(), data.getString("scene")));
        return true;
    }));
    private final Runnable timeout = () -> {
        // Do not release the gate: native work may still be running in the service.
        log("Generation has exceeded 120 s. It may still be running; no second job was started.");
    };
    private final ServiceConnection connection = new ServiceConnection() {
        public void onServiceConnected(ComponentName name, IBinder service) {
            generator = new Messenger(service); log("Generator process connected");
        }
        public void onServiceDisconnected(ComponentName name) {
            generator = null; generating = false; main.removeCallbacks(timeout);
            log("Generator process disconnected; native crash is possible. Inspect LiveEffectLab/logcat.");
        }
    };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout root = new LinearLayout(this); root.setOrientation(1); root.setPadding(16, 16, 16, 16);
        setContentView(root);
        TextView title = new TextView(this); title.setText("Live Effect Lab — isolated experiment");
        title.setTextSize(22); root.addView(title);
        TextView note = new TextView(this);
        note.setText("Imports stay in this app. Native code is experimental. Nothing is applied to your wallpaper.");
        root.addView(note);
        LinearLayout row = new LinearLayout(this); root.addView(row);
        button(row, "Photo", () -> pick(PHOTO, "image/*"));
        button(row, "Subject mask", () -> pick(MASK, "image/*"));
        button(row, "Import scene", () -> pick(SCENE, "*/*"));
        LinearLayout actions = new LinearLayout(this); root.addView(actions);
        button(actions, "Samsung Spatial AI", this::generate);
        button(actions, "Play", this::play);
        button(actions, "Pause", this::pause);
        button(actions, "Save diagnostics", this::saveDiagnostics);
        LinearLayout replicaActions = new LinearLayout(this); root.addView(replicaActions);
        button(replicaActions, "Alignment sample", this::createAlignmentSample);
        button(replicaActions, "Experimental live effect preview", this::startExperimentalPreview);
        button(replicaActions, "Stop preview", this::stopExperimentalPreview);
        button(replicaActions, "Set test wallpaper", this::selectExperimentalWallpaper);
        CheckBox mask = new CheckBox(this); mask.setText("Use imported subject mask for generation");
        mask.setOnCheckedChangeListener((view, checked) -> useMask = checked); root.addView(mask);
        slider(root, "Sensor gain", 50, 25, value -> gain = value / 10f);
        slider(root, "Movement", 30, 10, value -> movement = value / 100f);
        LinearLayout panes = new LinearLayout(this);
        root.addView(panes, new LinearLayout.LayoutParams(-1, 0, 1));
        FrameLayout wallpaper = new FrameLayout(this);
        panes.addView(wallpaper, new LinearLayout.LayoutParams(0, -1, 1));
        surface = new SurfaceView(this); surface.getHolder().addCallback(this);
        wallpaper.addView(surface, new FrameLayout.LayoutParams(-1, -1));
        clock = new TextView(this); clock.setText("12:45"); clock.setTextSize(42);
        clock.setTextColor(Color.WHITE); clock.setGravity(Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        wallpaper.addView(clock, new FrameLayout.LayoutParams(-1, -1));
        experimentalPreview = new ExperimentalLiveEffectPreview(this);
        experimentalPreview.setVisibility(View.GONE);
        wallpaper.addView(experimentalPreview, new FrameLayout.LayoutParams(-1, -1));
        FrameLayout diagnosticPane = new FrameLayout(this);
        panes.addView(diagnosticPane, new LinearLayout.LayoutParams(0, -1, 1));
        maskStatus = new TextView(this); maskStatus.setTextColor(Color.WHITE); maskStatus.setBackgroundColor(0xff202020);
        maskStatus.setGravity(Gravity.CENTER); maskStatus.setPadding(12, 12, 12, 12);
        maskStatus.setText("Samsung frame mask\n\nUNAVAILABLE\n\nNo mask output from ArcSoftRealityRender.\nClock occlusion: OFF");
        diagnosticPane.addView(maskStatus, new FrameLayout.LayoutParams(-1, -1));
        maskDiagnostic = new MaskDiagnosticView(this);
        maskDiagnostic.setVisibility(View.GONE);
        diagnosticPane.addView(maskDiagnostic, new FrameLayout.LayoutParams(-1, -1));
        experimentalPreview.setDiagnostic(maskDiagnostic);
        maskDiagnostic.setSource(experimentalPreview);
        frameStatus = new TextView(this); root.addView(frameStatus);
        ScrollView scroll = new ScrollView(this); status = new TextView(this); status.setTextIsSelectable(true);
        scroll.addView(status); root.addView(scroll, new LinearLayout.LayoutParams(-1, 180));
        SensorManager sm = (SensorManager)getSystemService(SENSOR_SERVICE);
        log("Game rotation vector: " + (sm.getDefaultSensor(15) != null));
        log("ABI=" + android.os.Build.SUPPORTED_ABIS[0] + "; generation is routed through Samsung SpatialAiService");
        bound = bindService(new Intent(this, GeneratorService.class), connection, BIND_AUTO_CREATE);
        if (!bound) log("Cannot bind generator service");
    }
    private void button(LinearLayout row, String label, Runnable action) {
        Button button = new Button(this); button.setText(label);
        button.setTextSize(12); row.addView(button, new LinearLayout.LayoutParams(0, -2, 1));
        button.setOnClickListener(v -> action.run());
    }
    private interface Value { void set(int value); }
    private void slider(LinearLayout root, String label, int max, int initial, Value setter) {
        TextView text = new TextView(this); text.setText(label + " (applies on Play)"); root.addView(text);
        SeekBar bar = new SeekBar(this); bar.setMax(max); bar.setProgress(initial); root.addView(bar);
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar b, int value, boolean user) { setter.set(value); }
            public void onStartTrackingTouch(SeekBar b) { }
            public void onStopTrackingTouch(SeekBar b) { }
        });
    }
    private void pick(int request, String type) {
        if (generating || importing) { log("Wait for the current import/generation"); return; }
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType(type).addCategory(Intent.CATEGORY_OPENABLE);
        startActivityForResult(intent, request);
    }
    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (result != RESULT_OK || data == null || data.getData() == null) return;
        stopExperimentalPreview();
        Uri uri = data.getData(); importing = true; alignmentSample = false; releaseRenderer(); loadedScene = null;
        io.execute(() -> {
            try {
                if (request == SCENE) {
                    File file = new File(getFilesDir(), "imported.scene");
                    try (InputStream in = getContentResolver().openInputStream(uri); FileOutputStream out = new FileOutputStream(file)) {
                        byte[] bytes = new byte[65536]; int n; long total = 0;
                        while ((n = in.read(bytes)) != -1) {
                            total += n; if (total > 128L * 1024 * 1024) throw new IOException("Scene too large");
                            out.write(bytes, 0, n);
                        }
                    }
                    ByteBuffer scene = DonorRuntime.scene(file);
                    main.post(() -> { loadedScene = scene; log("Imported scene, " + scene.remaining() + " bytes; press Play"); });
                } else {
                    BitmapFactory.Options options = new BitmapFactory.Options(); options.inJustDecodeBounds = true;
                    try (InputStream in = getContentResolver().openInputStream(uri)) { BitmapFactory.decodeStream(in, null, options); }
                    if (options.outWidth <= 0 || options.outHeight <= 0) throw new IOException("Invalid image");
                    options.inSampleSize = 1;
                    while (Math.max(options.outWidth, options.outHeight) / options.inSampleSize > 1024) options.inSampleSize *= 2;
                    options.inJustDecodeBounds = false; options.inPreferredConfig = Bitmap.Config.ARGB_8888;
                    Bitmap bitmap;
                    try (InputStream in = getContentResolver().openInputStream(uri)) { bitmap = BitmapFactory.decodeStream(in, null, options); }
                    if (bitmap == null) throw new IOException("Cannot decode image");
                    File file = new File(getFilesDir(), request == MASK ? "subject.png" : "photo.png");
                    try (FileOutputStream out = new FileOutputStream(file)) {
                        if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) throw new IOException("Cannot save image");
                    }
                    String description = (request == MASK ? "Subject mask" : "Photo") + " imported: " + bitmap.getWidth() + "×" + bitmap.getHeight();
                    bitmap.recycle(); main.post(() -> log(description));
                }
            } catch (Throwable failure) { main.post(() -> log(DonorRuntime.error(failure))); }
            finally { main.post(() -> importing = false); }
        });
    }
    private void generate() {
        if (generating || importing || generator == null) { log("Generator busy or not connected"); return; }
        if (!new File(getFilesDir(), "photo.png").exists()) { log("Import a photo first"); return; }
        if (useMask && !new File(getFilesDir(), "subject.png").exists()) { log("Import the subject mask first"); return; }
        stopExperimentalPreview(); releaseRenderer(); loadedScene = null; generating = true;
        Message message = Message.obtain(null, 1); Bundle data = new Bundle();
        data.putLong("requestId", System.currentTimeMillis());
        data.putBoolean("mask", alignmentSample || useMask); data.putBoolean("alignmentSample", alignmentSample);
        data.putFloat("focal", 35f); message.setData(data); message.replyTo = receiver;
        try { generator.send(message); log("Calling Samsung Spatial Core transaction 2; focal length=35 mm; aligned mask=" + (alignmentSample || useMask)); main.postDelayed(timeout, 120000); }
        catch (RemoteException failure) { generating = false; log(DonorRuntime.error(failure)); }
    }
    private void loadScene(File file) {
        importing = true;
        io.execute(() -> {
            try { ByteBuffer scene = DonorRuntime.scene(file); main.post(() -> { loadedScene = scene; log("Scene ready; press Play"); }); }
            catch (Throwable failure) { main.post(() -> log(DonorRuntime.error(failure))); }
            finally { main.post(() -> importing = false); }
        });
    }
    private void play() {
        if (!foreground || !ready || loadedScene == null || generating || importing) { log("Need a ready scene and visible surface"); return; }
        releaseRenderer();
        try {
            Class<?> renderType = DonorRuntime.type(this, "com.arcsoft.ai3dphoto.ArcSoftRealityRender");
            Class<?> builderType = DonorRuntime.type(this, "com.arcsoft.ai3dphoto.ArcSoftAI3DPhoto$RenderConfig$Builder");
            Class<?> configType = DonorRuntime.type(this, "com.arcsoft.ai3dphoto.ArcSoftAI3DPhoto$RenderConfig");
            Class<?> listenerType = DonorRuntime.type(this, "com.arcsoft.ai3dphoto.ArcSoftAI3DPhoto$RendererListener");
            Object builder = builderType.getConstructor().newInstance();
            DonorRuntime.call(builder, "surfaceSize", new Class<?>[]{int.class, int.class}, surface.getWidth(), surface.getHeight());
            DonorRuntime.call(builder, "maxRefreshFrequency", new Class<?>[]{int.class}, 30);
            DonorRuntime.call(builder, "sensorGain", new Class<?>[]{float.class}, gain);
            DonorRuntime.call(builder, "maxMovement", new Class<?>[]{float.class}, movement);
            DonorRuntime.call(builder, "visualROI", new Class<?>[]{Rect.class}, new Rect(0, 0, surface.getWidth(), surface.getHeight()));
            Object config = DonorRuntime.call(builder, "build", new Class<?>[]{});
            frames.set(0);
            Object listener = Proxy.newProxyInstance(listenerType.getClassLoader(), new Class<?>[]{listenerType}, (proxy, method, args) -> {
                String name = method.getName();
                if (name.equals("hashCode")) return System.identityHashCode(proxy);
                if (name.equals("equals")) return proxy == args[0];
                if (name.equals("toString")) return "LiveEffectLabListener";
                if (name.equals("onFrameDraw")) {
                    long frame = frames.incrementAndGet();
                    if (frame % 30 == 0) main.post(() -> frameStatus.setText("Renderer callbacks: " + frame + " | matched masks: 0 | occlusion OFF"));
                } else main.post(() -> log("Renderer: " + name));
                return null;
            });
            renderer = renderType.getConstructor(Context.class, Surface.class, configType, listenerType)
                    .newInstance(this, surface.getHolder().getSurface(), config, listener);
            DonorRuntime.call(renderer, "updateConfig", new Class<?>[]{configType}, config);
            DonorRuntime.call(renderer, "update3DModel", new Class<?>[]{ByteBuffer.class}, loadedScene.duplicate().order(ByteOrder.nativeOrder()));
            DonorRuntime.call(renderer, "resume", new Class<?>[]{});
            log("Playback requested. The right pane remains unavailable until a real mask bridge exists.");
        } catch (Throwable failure) { log(DonorRuntime.error(failure)); releaseRenderer(); }
    }
    private void createAlignmentSample() {
        if (importing || generating) { log("Wait for the current import/generation to finish"); return; }
        importing = true;
        stopExperimentalPreview();
        io.execute(() -> {
            try {
                int width = 512, height = 1024;
                Bitmap photo = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
                Canvas scene = new Canvas(photo);
                Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
                paint.setShader(new LinearGradient(0, 0, 0, height, 0xff8fc8e8, 0xffe6f0d7, Shader.TileMode.CLAMP));
                scene.drawRect(0, 0, width, height, paint); paint.setShader(null);
                paint.setColor(0xfff5dc85); scene.drawCircle(398, 135, 54, paint);
                paint.setColor(0xff71967a); scene.drawOval(15, 565, 260, 770, paint);
                paint.setColor(0xff65876f); scene.drawOval(250, 610, 535, 820, paint);
                Path silhouette = new Path();
                silhouette.addOval(200, 145, 312, 257, Path.Direction.CW);
                silhouette.moveTo(207, 255); silhouette.cubicTo(175, 282, 165, 340, 171, 422);
                silhouette.lineTo(145, 523); silhouette.cubicTo(142, 548, 176, 560, 188, 535);
                silhouette.lineTo(221, 431); silhouette.lineTo(226, 586); silhouette.lineTo(199, 875);
                silhouette.cubicTo(196, 905, 235, 912, 245, 882); silhouette.lineTo(266, 650);
                silhouette.lineTo(282, 882); silhouette.cubicTo(286, 911, 326, 907, 324, 876);
                silhouette.lineTo(310, 585); silhouette.lineTo(319, 435); silhouette.lineTo(345, 532);
                silhouette.cubicTo(354, 560, 391, 547, 382, 518); silhouette.lineTo(350, 398);
                silhouette.cubicTo(342, 326, 329, 274, 301, 255); silhouette.close();
                paint.setColor(0xff354d77); scene.drawPath(silhouette, paint);
                paint.setColor(0xffffc89c); scene.drawOval(203, 151, 309, 251, paint);
                paint.setColor(0xff202c3a); scene.drawOval(196, 140, 316, 225, paint);

                Bitmap mask = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
                Canvas maskCanvas = new Canvas(mask);
                paint.setColor(Color.WHITE); maskCanvas.drawPath(silhouette, paint);
                maskCanvas.drawOval(203, 151, 309, 251, paint);
                File photoFile = new File(getFilesDir(), "alignment-photo.png");
                File maskFile = new File(getFilesDir(), "alignment-subject.png");
                try (FileOutputStream out = new FileOutputStream(photoFile)) {
                    if (!photo.compress(Bitmap.CompressFormat.PNG, 100, out)) throw new IOException("Could not save sample photo");
                }
                try (FileOutputStream out = new FileOutputStream(maskFile)) {
                    if (!mask.compress(Bitmap.CompressFormat.PNG, 100, out)) throw new IOException("Could not save sample mask");
                }
                photo.recycle(); mask.recycle();
                main.post(() -> { importing = false; alignmentSample = true; log("Generated aligned 512×1024 scene/mask sample in separate app-private files; existing imports preserved"); startExperimentalPreview(); });
            } catch (Throwable failure) { main.post(() -> { importing = false; log("Alignment sample: " + DonorRuntime.error(failure)); }); }
        });
    }

    private void startExperimentalPreview() {
        if (importing || generating) { log("Wait for import or scene generation to finish"); return; }
        File photo = new File(getFilesDir(), alignmentSample ? "alignment-photo.png" : "photo.png");
        File mask = new File(getFilesDir(), alignmentSample ? "alignment-subject.png" : "subject.png");
        if (!photo.isFile() || !mask.isFile()) {
            log("Experimental live effect preview needs both a photo and an aligned grayscale subject mask");
            return;
        }
        pause(); releaseRenderer();
        surface.setVisibility(View.GONE); clock.setVisibility(View.GONE);
        experimentalPreview.setVisibility(View.VISIBLE); experimentalPreview.setTracking(foreground);
        maskStatus.setVisibility(View.GONE); maskDiagnostic.clearMask();
        maskDiagnostic.setVisibility(View.VISIBLE);
        io.execute(() -> {
            try {
                Bitmap cleanPlate = null;
                if (!alignmentSample) {
                    if (!REAL_WALLPAPER_SHA256.equals(sha256(photo)) || !REAL_MASK_SHA256.equals(sha256(mask))) {
                        throw new IOException("The clean plate and mask proof are pinned to the imported real wallpaper and its aligned mask. Re-import both original files.");
                    }
                    try (InputStream in = getAssets().open("experimental-live-effect/clean-background.png")) {
                        BitmapFactory.Options options = new BitmapFactory.Options();
                        options.inPreferredConfig = Bitmap.Config.ARGB_8888;
                        cleanPlate = BitmapFactory.decodeStream(in, null, options);
                    }
                    if (cleanPlate == null) throw new IOException("The clean background plate could not be loaded");
                }
                experimentalPreview.loadLayers(photo, mask, cleanPlate);
                main.post(() -> log(alignmentSample
                        ? "Alignment sample ready; real-wallpaper clean-plate proof is a separate run."
                        : "Real wallpaper ready: inpainted clean background and moving cutout are shown together; the right pane uses the same foreground frame transform for its mask."));
            } catch (Throwable failure) {
                main.post(() -> log("Experimental live effect preview: " + DonorRuntime.error(failure)));
            }
        });
    }
    private void selectExperimentalWallpaper() {
        try {
            Intent intent = new Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER);
            intent.putExtra(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,
                    new ComponentName(this, ExperimentalLiveEffectWallpaperService.class));
            startActivity(intent);
        } catch (Throwable failure) {
            log("Wallpaper selection unavailable: " + DonorRuntime.error(failure));
        }
    }
    private static String sha256(File file) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (InputStream in = new FileInputStream(file)) {
            byte[] buffer = new byte[16384];
            int count;
            while ((count = in.read(buffer)) != -1) digest.update(buffer, 0, count);
        }
        StringBuilder result = new StringBuilder(64);
        for (byte value : digest.digest()) result.append(String.format(java.util.Locale.ROOT, "%02x", value & 255));
        return result.toString();
    }
    private void stopExperimentalPreview() {
        experimentalPreview.setTracking(false); experimentalPreview.setVisibility(View.GONE);
        if (maskDiagnostic != null) {
            maskDiagnostic.setVisibility(View.GONE);
            maskDiagnostic.clearMask();
        }
        if (maskStatus != null) maskStatus.setVisibility(View.VISIBLE);
        surface.setVisibility(View.VISIBLE); clock.setVisibility(View.VISIBLE);
    }
    private void pause() {
        if (renderer != null) try { DonorRuntime.call(renderer, "pause", new Class<?>[]{}); } catch (Throwable failure) { log(DonorRuntime.error(failure)); }
    }
    private void releaseRenderer() {
        Object previous = renderer; renderer = null;
        if (previous != null) try { DonorRuntime.call(previous, "release", new Class<?>[]{}); }
        catch (Throwable failure) { log(DonorRuntime.error(failure)); }
    }
    private void saveDiagnostics() {
        try (FileOutputStream out = new FileOutputStream(new File(getFilesDir(), "diagnostics.txt"))) {
            out.write(diagnostics.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            log("Saved private diagnostics.txt (available through adb run-as)");
        } catch (IOException failure) { log(DonorRuntime.error(failure)); }
    }
    private void log(String text) {
        android.util.Log.i("LiveEffectLab", text);
        diagnostics.append(System.currentTimeMillis()).append(' ').append(text).append('\n');
        if (diagnostics.length() > 24000) diagnostics.delete(0, 12000);
        if (status != null) status.setText(diagnostics.toString());
    }
    public void surfaceCreated(SurfaceHolder holder) { ready = true; }
    public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) { releaseRenderer(); ready = width > 0 && height > 0; }
    public void surfaceDestroyed(SurfaceHolder holder) { ready = false; releaseRenderer(); }
    @Override protected void onResume() { super.onResume(); foreground = true; if (experimentalPreview != null && experimentalPreview.getVisibility() == View.VISIBLE) experimentalPreview.setTracking(true); }
    @Override protected void onPause() { foreground = false; if (experimentalPreview != null) experimentalPreview.setTracking(false); releaseRenderer(); super.onPause(); }
    @Override protected void onDestroy() {
        releaseRenderer(); if (experimentalPreview != null) experimentalPreview.release(); main.removeCallbacks(timeout); if (bound) unbindService(connection);
        io.shutdown(); super.onDestroy();
    }
}
