// Copyright (c) 2026 Rezoss
// SPDX-License-Identifier: GPL-3.0-or-later
package io.mesalabs.liveeffectlab;

import android.app.Activity;
import android.app.WallpaperManager;
import android.content.ComponentName;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.security.MessageDigest;
import java.util.Locale;

/** Small wallpaper-only launcher for the Magisk test module. */
public final class WallpaperTestActivity extends Activity {
    private static final int PHOTO = 10, MASK = 11;
    private static final String PHOTO_SHA = "e79ee7392ae787bc9a3c2c13d0ed1494d687aa6993b7d40b06252d0a5a118fb0";
    private static final String MASK_SHA = "1eff08da0f079e9a92dadab2e738931972dc1348138cd5da9137388350ac3a0c";
    private TextView status;
    private ExperimentalLiveEffectPreview preview;
    private MaskDiagnosticView maskView;
    private Button select;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(10, 10, 10, 10);
        setContentView(root);
        TextView title = new TextView(this);
        title.setText("Experimental Live Effect · isolated wallpaper test");
        title.setTextSize(18);
        root.addView(title);
        LinearLayout actions = new LinearLayout(this);
        root.addView(actions);
        addButton(actions, "Choose photo", () -> choose(PHOTO));
        addButton(actions, "Choose mask", () -> choose(MASK));
        addButton(actions, "Preview", this::loadPreview);
        select = addButton(actions, "Set wallpaper", this::selectWallpaper);
        LinearLayout panes = new LinearLayout(this);
        root.addView(panes, new LinearLayout.LayoutParams(-1, 0, 1));
        preview = new ExperimentalLiveEffectPreview(this);
        panes.addView(preview, new LinearLayout.LayoutParams(0, -1, 1));
        maskView = new MaskDiagnosticView(this);
        maskView.setSource(preview);
        preview.setDiagnostic(maskView);
        panes.addView(maskView, new LinearLayout.LayoutParams(0, -1, 1));
        status = new TextView(this);
        root.addView(status);
        status.setText("Testing is pinned to the validated photo and matching mask. Samsung wallpaper type 408 is not changed.");
        select.setEnabled(false);
        loadPreview();
    }

    private Button addButton(LinearLayout row, String label, Runnable action) {
        Button button = new Button(this);
        button.setText(label);
        button.setTextSize(11);
        row.addView(button, new LinearLayout.LayoutParams(0, -2, 1));
        button.setOnClickListener(view -> action.run());
        return button;
    }

    private void choose(int request) {
        Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        pick.setType("image/*");
        pick.addCategory(Intent.CATEGORY_OPENABLE);
        startActivityForResult(pick, request);
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (result != RESULT_OK || data == null || data.getData() == null) return;
        String name = request == PHOTO ? "photo.png" : request == MASK ? "subject.png" : null;
        if (name == null) return;
        try (InputStream in = getContentResolver().openInputStream(data.getData());
             FileOutputStream out = new FileOutputStream(new File(getFilesDir(), name))) {
            if (in == null) throw new IllegalStateException("Selected image cannot be opened");
            byte[] buffer = new byte[32768];
            int count;
            while ((count = in.read(buffer)) >= 0) out.write(buffer, 0, count);
            status.setText("Imported " + name + ". Photo and mask must be the exact aligned test pair.");
            loadPreview();
        } catch (Throwable failure) {
            status.setText("Import failed: " + failure.getClass().getSimpleName() + ": " + failure.getMessage());
            select.setEnabled(false);
        }
    }

    private void loadPreview() {
        File photo = new File(getFilesDir(), "photo.png");
        File mask = new File(getFilesDir(), "subject.png");
        try {
            if (!PHOTO_SHA.equals(sha256(photo)) || !MASK_SHA.equals(sha256(mask))) {
                select.setEnabled(false);
                status.setText("Clean-plate wallpaper test unavailable: import the validated photo and its matching mask.");
                return;
            }
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inPreferredConfig = Bitmap.Config.ARGB_8888;
            Bitmap plate;
            try (InputStream in = getAssets().open("experimental-live-effect/clean-background.png")) {
                plate = BitmapFactory.decodeStream(in, null, options);
            }
            if (plate == null) throw new IllegalStateException("Clean background asset is missing");
            preview.loadLayers(photo, mask, plate);
            preview.setVisibility(View.VISIBLE);
            preview.setTracking(true);
            maskView.setVisibility(View.VISIBLE);
            select.setEnabled(true);
            status.setText("Verified pair ready · matching subject mask shown beside the moving wallpaper.");
        } catch (Throwable failure) {
            select.setEnabled(false);
            status.setText("Preview unavailable: " + failure.getClass().getSimpleName() + ": " + failure.getMessage());
        }
    }

    private void selectWallpaper() {
        try {
            Intent intent = new Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER);
            intent.putExtra(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,
                    new ComponentName(this, ExperimentalLiveEffectWallpaperService.class));
            startActivity(intent);
        } catch (Throwable failure) {
            status.setText("Wallpaper picker unavailable: " + failure.getClass().getSimpleName() + ": " + failure.getMessage());
        }
    }

    private static String sha256(File file) throws Exception {
        if (!file.isFile()) return "";
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (InputStream in = new FileInputStream(file)) {
            byte[] buffer = new byte[16384];
            int count;
            while ((count = in.read(buffer)) != -1) digest.update(buffer, 0, count);
        }
        StringBuilder value = new StringBuilder(64);
        for (byte b : digest.digest()) value.append(String.format(Locale.ROOT, "%02x", b & 255));
        return value.toString();
    }

    @Override protected void onResume() {
        super.onResume();
        if (preview != null && preview.getVisibility() == View.VISIBLE) preview.setTracking(true);
    }

    @Override protected void onPause() {
        if (preview != null) preview.setTracking(false);
        super.onPause();
    }

    @Override protected void onDestroy() {
        if (preview != null) preview.release();
        if (maskView != null) maskView.clearMask();
        super.onDestroy();
    }
}
