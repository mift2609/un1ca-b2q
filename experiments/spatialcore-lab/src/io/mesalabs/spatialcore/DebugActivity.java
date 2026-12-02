// Copyright (c) 2026 Rezoss
// SPDX-License-Identifier: GPL-3.0-or-later
package io.mesalabs.spatialcore;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Bundle;
import android.util.Log;

import io.mesalabs.depthwall.SpatialScene;

import java.io.File;
import java.io.FileOutputStream;

/**
 * Lab-only: build a scene from a file without Photo Editor and dump it for the offline renderer.
 *   adb shell run-as io.mesalabs.spatialcore cp /data/local/tmp/in.jpg files/in.jpg
 *   adb shell am start -n io.mesalabs.spatialcore/.DebugActivity --es in in.jpg --ef focal 23 --es out car
 * Writes files/dump/<out>.3gds, <out>.depth (1024^2 f32 LE) and <out>.png (input as decoded).
 */
public final class DebugActivity extends Activity {
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        String in = getIntent().getStringExtra("in"), out = getIntent().getStringExtra("out");
        float focal = getIntent().getFloatExtra("focal", 23f);
        if (out == null) out = "scene";
        final String name = out;
        new Thread(() -> {
            try {
                Bitmap img = BitmapFactory.decodeFile(new File(getFilesDir(), in).getAbsolutePath());
                if (img == null) throw new IllegalArgumentException("cannot decode " + in);
                long w = Math.max(img.getWidth(), img.getHeight());
                if (w > 1930) img = Bitmap.createScaledBitmap(img, (int) (img.getWidth() * 1930f / w), (int) (img.getHeight() * 1930f / w), true);
                SpatialScene.Result r = SpatialScene.build(this, img, null, focal);
                File dir = new File(getFilesDir(), "dump");
                dir.mkdirs();
                try (FileOutputStream os = new FileOutputStream(new File(dir, name + ".3gds"))) { os.write(r.scene); }
                java.nio.ByteBuffer d = java.nio.ByteBuffer.allocate(r.depth.length * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN);
                d.asFloatBuffer().put(r.depth);
                try (FileOutputStream os = new FileOutputStream(new File(dir, name + ".depth"))) { os.write(d.array()); }
                try (FileOutputStream os = new FileOutputStream(new File(dir, name + ".png"))) { img.compress(Bitmap.CompressFormat.PNG, 100, os); }
                Log.i("SpatialCoreLab", "dump ok: " + name + " " + img.getWidth() + "x" + img.getHeight());
            } catch (Throwable t) {
                Log.e("SpatialCoreLab", "dump failed", t);
            }
            runOnUiThread(this::finish);
        }).start();
    }
}
