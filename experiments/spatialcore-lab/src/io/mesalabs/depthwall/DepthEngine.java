// Copyright (c) 2026 Rezoss
// SPDX-License-Identifier: GPL-3.0-or-later
package io.mesalabs.depthwall;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.graphics.Bitmap;
import android.util.Log;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/** Depth Anything V2 Small (518x518, A16W8, SM8550 HTP cache) via the APK-bundled SNPE. */
final class DepthEngine {
    static final int SIZE = 518;
    private static final String TAG = "DepthWall";
    private static final String DLC_ASSET = "models/da2s_518_a16w8_sm8550.dlc";
    private static DepthEngine instance;

    private final long handle;
    final String info;

    private DepthEngine(long handle, String info) { this.handle = handle; this.info = info; }

    static synchronized DepthEngine get(Context context) throws IOException {
        if (instance != null) return instance;
        System.loadLibrary("depthwall_jni");
        File dlc = installModel(context);
        String libDir = context.getApplicationInfo().nativeLibraryDir;
        long h = nativeCreate(libDir, dlc.getAbsolutePath(), true);
        String info = nativeInfo();
        Log.i(TAG, "engine: " + info);
        if (h == 0) throw new IOException("SNPE init failed: " + info);
        instance = new DepthEngine(h, info);
        return instance;
    }

    /** Returns raw relative inverse depth (bigger = nearer), SIZE*SIZE floats, row-major. */
    synchronized float[] infer(Bitmap photo) throws IOException {
        Bitmap scaled = Bitmap.createScaledBitmap(photo, SIZE, SIZE, true);
        int[] px = new int[SIZE * SIZE];
        scaled.getPixels(px, 0, SIZE, 0, 0, SIZE, SIZE);
        if (scaled != photo) scaled.recycle();
        float[] in = new float[SIZE * SIZE * 3];
        for (int i = 0, j = 0; i < px.length; i++) {
            int c = px[i];
            in[j++] = ((c >> 16) & 0xff) / 255f;
            in[j++] = ((c >> 8) & 0xff) / 255f;
            in[j++] = (c & 0xff) / 255f;
        }
        float[] out = new float[SIZE * SIZE];
        int rc = nativeRun(handle, in, out);
        if (rc != 0) throw new IOException("inference failed rc=" + rc + ": " + nativeInfo());
        return out;
    }

    /** Copies the DLC out of the APK once (SNPE reads it from a regular file). */
    private static File installModel(Context context) throws IOException {
        File dir = new File(context.getFilesDir(), "models");
        File out = new File(dir, "da2s_518_a16w8_sm8550.dlc");
        long expected;
        try (AssetFileDescriptor fd = context.getAssets().openFd(DLC_ASSET)) { expected = fd.getLength(); }
        catch (java.io.FileNotFoundException lite) {
            // Lite build: no bundled model; reuse the copy a full build already installed.
            if (out.isFile() && out.length() > 0) return out;
            throw new IOException("Lite build: install a full Spatial Core lab APK once to provision the model");
        }
        if (out.isFile() && out.length() == expected) return out;
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("mkdir " + dir);
        File tmp = new File(dir, out.getName() + ".tmp");
        try (InputStream is = context.getAssets().open(DLC_ASSET); OutputStream os = new FileOutputStream(tmp)) {
            byte[] buf = new byte[1 << 20];
            for (int n; (n = is.read(buf)) > 0; ) os.write(buf, 0, n);
        }
        if (!tmp.renameTo(out)) throw new IOException("rename " + tmp);
        return out;
    }

    private static native long nativeCreate(String libDir, String dlcPath, boolean allowDsp);
    private static native String nativeInfo();
    private static native int nativeRun(long handle, float[] in, float[] out);
    @SuppressWarnings("unused") private static native void nativeRelease(long handle);
}
