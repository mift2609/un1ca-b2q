// Copyright (c) 2026 Rezoss
// SPDX-License-Identifier: GPL-3.0-or-later
package io.mesalabs.depthwall;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * App-private wallpaper content: photo.jpg + depth.bin (header + SIZE*SIZE LE floats) + settings.
 * Written atomically (tmp + rename); the wallpaper reloads when the generation changes.
 */
final class DepthStore {
    static final class Content {
        Bitmap photo;
        float[] depth;
        int depthW, depthH;
        float focus;
    }

    private static final int MAGIC = 0x44575031; // "DWP1"

    private DepthStore() {}

    private static File dir(Context c) { return new File(c.getFilesDir(), "wall"); }

    static void save(Context c, Bitmap photo, float[] depth, int w, int h, float focus) throws IOException {
        File d = dir(c);
        if (!d.isDirectory() && !d.mkdirs()) throw new IOException("mkdir " + d);
        File pt = new File(d, "photo.jpg.tmp"), dt = new File(d, "depth.bin.tmp");
        try (FileOutputStream os = new FileOutputStream(pt)) {
            if (!photo.compress(Bitmap.CompressFormat.JPEG, 94, os)) throw new IOException("jpeg encode");
        }
        ByteBuffer bb = ByteBuffer.allocate(16 + depth.length * 4).order(ByteOrder.LITTLE_ENDIAN);
        bb.putInt(MAGIC).putInt(w).putInt(h).putFloat(focus);
        for (float v : depth) bb.putFloat(v);
        try (FileOutputStream os = new FileOutputStream(dt)) { os.write(bb.array()); }
        if (!pt.renameTo(new File(d, "photo.jpg")) || !dt.renameTo(new File(d, "depth.bin")))
            throw new IOException("rename");
        bumpGeneration(c);
    }

    static Content load(Context c) {
        File d = dir(c), p = new File(d, "photo.jpg"), dp = new File(d, "depth.bin");
        if (!p.isFile() || !dp.isFile()) return null;
        try {
            byte[] raw = new byte[(int) dp.length()];
            try (DataInputStream is = new DataInputStream(new FileInputStream(dp))) { is.readFully(raw); }
            ByteBuffer bb = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
            if (bb.getInt() != MAGIC) return null;
            Content ct = new Content();
            ct.depthW = bb.getInt(); ct.depthH = bb.getInt(); ct.focus = bb.getFloat();
            if (ct.depthW <= 0 || ct.depthH <= 0 || raw.length != 16 + ct.depthW * ct.depthH * 4) return null;
            ct.depth = new float[ct.depthW * ct.depthH];
            bb.asFloatBuffer().get(ct.depth);
            ct.photo = BitmapFactory.decodeFile(p.getAbsolutePath());
            return ct.photo == null ? null : ct;
        } catch (IOException e) {
            return null;
        }
    }

    // ---- settings + generation (tiny binary file so the wallpaper process can poll cheaply) ----
    static final class Settings { float strength = 0.5f; long generation; }

    static Settings settings(Context c) {
        Settings s = new Settings();
        File f = new File(dir(c), "settings.bin");
        if (!f.isFile()) return s;
        try (DataInputStream is = new DataInputStream(new BufferedInputStream(new FileInputStream(f)))) {
            s.strength = is.readFloat();
            s.generation = is.readLong();
        } catch (IOException ignored) {}
        return s;
    }

    static void putStrength(Context c, float strength) throws IOException {
        Settings s = settings(c);
        s.strength = strength;
        s.generation++;
        write(c, s);
    }

    private static void bumpGeneration(Context c) throws IOException {
        Settings s = settings(c);
        s.generation++;
        write(c, s);
    }

    private static void write(Context c, Settings s) throws IOException {
        File d = dir(c);
        if (!d.isDirectory() && !d.mkdirs()) throw new IOException("mkdir " + d);
        File t = new File(d, "settings.bin.tmp");
        try (DataOutputStream os = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(t)))) {
            os.writeFloat(s.strength);
            os.writeLong(s.generation);
        }
        if (!t.renameTo(new File(d, "settings.bin"))) throw new IOException("rename settings");
    }
}
