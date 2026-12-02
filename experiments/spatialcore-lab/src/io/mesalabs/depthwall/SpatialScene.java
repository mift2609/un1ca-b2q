// Copyright (c) 2026 Rezoss
// SPDX-License-Identifier: GPL-3.0-or-later
package io.mesalabs.depthwall;

import android.content.Context;
import android.graphics.Bitmap;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.Properties;

/**
 * Clean-room replacement for Spatial Core's generate3DSceneWithDepth: Depth Anything V2 depth ->
 * one pixel-aligned Gaussian per grid cell -> Samsung "3GDS" v6 scene (KTX2 RGBA16F x4 layers)
 * plus a 1024x1024 float32 depth map. Format reverse-engineered in
 * out/archived/recompose_3gds/SPEC.txt.
 */
public final class SpatialScene {
    private static final String TAG = "SpatialCoreLab";
    public static final int DEPTH_SIZE = 1024;

    public static final class Result {
        public final byte[] scene;
        public final float[] depth;   // DEPTH_SIZE^2, row-major
        Result(byte[] scene, float[] depth) { this.scene = scene; this.depth = depth; }
    }

    private SpatialScene() {}

    private static Properties config(Context c) {
        Properties p = new Properties();
        File f = new File(c.getFilesDir(), "config.properties");
        if (f.isFile()) {
            try (FileInputStream in = new FileInputStream(f)) { p.load(in); } catch (Exception e) { Log.w(TAG, "config: " + e); }
        }
        return p;
    }

    private static float f(Properties p, String k, float d) {
        try { return Float.parseFloat(p.getProperty(k, Float.toString(d))); } catch (Exception e) { return d; }
    }

    public static Result build(Context ctx, Bitmap image, Bitmap mask, float focal35) throws Exception {
        long t0 = System.currentTimeMillis();
        Properties cfg = config(ctx);
        boolean gl = "gl".equals(cfg.getProperty("axis", "cv"));   // cv: +x right, +y down, +z fwd
        int longSide = (int) f(cfg, "grid", 640);
        float zNear = f(cfg, "znear", 2f), zFar = f(cfg, "zfar", 12f);
        float scaleMul = f(cfg, "scale", 0.75f), zScale = f(cfg, "zscale", 0.35f);
        boolean orient = f(cfg, "orient", 0f) != 0f;          // align splat discs to surface normal
        float edgeFade = f(cfg, "edgefade", 0f);               // 0 = off; larger = fade more at depth jumps
        float opacity = f(cfg, "opacity", 1f);
        float jitter = f(cfg, "jitter", 1.5f);                 // depth dither in half-float steps (0 = off)
        float gapFill = f(cfg, "gapfill", 0f);
        // The AGS renderer sorts by half(viewZ) every frame and orders equal keys arbitrarily,
        // so overlapping neighbours flicker. A fixed 2x2 depth pattern (in half-float steps)
        // keeps neighbouring keys distinct and their order stable while orbiting.
        float layer = f(cfg, "layer", 4f);                 // grow splats on depth jumps to bridge tears
        int blur = (int) f(cfg, "blur", 0f);                   // extra 3x3 box passes on the 518 depth map
        // Flying-pixel removal: inside a depth edge, snap each sample to the nearer of the local
        // near/far extremes so no splats float between the object and the background.
        boolean flyPix = f(cfg, "flypix", 1f) != 0f;
        int flyRad = (int) f(cfg, "flyrad", 3f);               // neighbourhood radius in 518-map pixels
        float flyThresh = f(cfg, "flythresh", 0.06f);          // relative depth range that counts as an edge
        if (focal35 < 1f) focal35 = 30f; else if (focal35 < 10f) focal35 *= 6f;

        int W = image.getWidth(), H = image.getHeight();
        DepthEngine engine = DepthEngine.get(ctx);
        int S = DepthEngine.SIZE;
        float[] near = DepthMap.prepare(engine.infer(image), S, S);   // 0..1, 1 = nearest

        // near-ness -> depth via linear disparity between zFar and zNear.
        float dNear = 1f / zNear, dFar = 1f / zFar;
        float[] z518 = new float[S * S];
        for (int i = 0; i < z518.length; i++) z518[i] = 1f / (dFar + near[i] * (dNear - dFar));
        for (int k = 0; k < blur; k++) z518 = box3(z518, S);
        if (flyPix) z518 = snapEdges(z518, S, flyRad, flyThresh);

        int gw, gh;
        if (W >= H) { gw = longSide; gh = Math.max(2, Math.round(longSide * (float) H / W)); }
        else { gh = longSide; gw = Math.max(2, Math.round(longSide * (float) W / H)); }
        int n = gw * gh;

        // Intrinsics as in ArcSoft's generator: f_px = image diagonal * f35 / 43.2666 (35mm diagonal).
        float fpx = (float) (Math.hypot(W, H) * focal35 / 43.266617);
        float cx = W * 0.5f, cy = H * 0.5f;
        float pix = (float) W / gw;                   // source pixels per grid cell

        Bitmap grid = Bitmap.createScaledBitmap(image, gw, gh, true);
        int[] rgb = new int[n];
        grid.getPixels(rgb, 0, gw, 0, 0, gw, gh);
        if (grid != image) grid.recycle();
        int[] maskPx = null;
        if (mask != null) {
            Bitmap m = Bitmap.createScaledBitmap(mask, gw, gh, true);
            maskPx = new int[n];
            m.getPixels(maskPx, 0, gw, 0, 0, gw, gh);
            if (m != mask) m.recycle();
        }

        short[] pos = new short[n * 4], rot = new short[n * 4], scl = new short[n * 4], col = new short[n * 4];
        float[] zs = new float[n], px = new float[n], py = new float[n];
        for (int v = 0, i = 0; v < gh; v++) {
            for (int u = 0; u < gw; u++, i++) {
                float x = (u + 0.5f) * W / gw, y = (v + 0.5f) * H / gh;
                float z = sample(z518, S, (x / W) * S - 0.5f, (y / H) * S - 0.5f);
                zs[i] = z; px[i] = (x - cx) / fpx * z; py[i] = (y - cy) / fpx * z;
            }
        }
        short one = Ktx2.half(1f), zero = Ktx2.half(0f);
        for (int v = 0, i = 0; v < gh; v++) {
            for (int u = 0; u < gw; u++, i++) {
                float X = px[i], Y = py[i], z = zs[i];
                // Local tangents from neighbours (cv frame), used for the normal and edge strength.
                int ir = u + 1 < gw ? i + 1 : i, il = u > 0 ? i - 1 : i, id = v + 1 < gh ? i + gw : i, iu = v > 0 ? i - gw : i;
                float tx0 = px[ir] - px[il], tx1 = py[ir] - py[il], tx2 = zs[ir] - zs[il];
                float ty0 = px[id] - px[iu], ty1 = py[id] - py[iu], ty2 = zs[id] - zs[iu];
                float jump = Math.max(Math.abs(tx2), Math.abs(ty2)) / Math.max(z * pix / fpx * 2f, 1e-6f);
                float a = opacity;
                if (edgeFade > 0f && jump > 4f) a = Math.max(0.15f, opacity / (1f + edgeFade * (jump - 4f) / 4f));
                float qx = 0f, qy = 0f, qz = 0f, qw = 1f;
                if (orient) {
                    // normal = ty x tx, facing the camera (towards -z)
                    float nx = ty1 * tx2 - ty2 * tx1, ny = ty2 * tx0 - ty0 * tx2, nz = ty0 * tx1 - ty1 * tx0;
                    float len = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
                    if (len > 1e-12f) {
                        nx /= len; ny /= len; nz /= len;
                        if (nz > 0) { nx = -nx; ny = -ny; nz = -nz; }
                        // rotation taking +z (disc normal) to n: q = (cross(z,n), 1 + dot(z,n)), normalized
                        float rx = -ny, ry = nx, rz = 0f, rw = 1f + nz;
                        if (rw < 1e-4f) { rx = 1f; ry = 0f; rw = 0f; }
                        float ql = (float) Math.sqrt(rx * rx + ry * ry + rz * rz + rw * rw);
                        qx = rx / ql; qy = ry / ql; qz = rz / ql; qw = rw / ql;
                    }
                }
                if (layer > 0f) {
                    float pattern = ((u & 1) * 2 + (v & 1)) - 1.5f;          // -1.5, -0.5, 0.5, 1.5
                    float k = 1f + pattern * layer * 0.00048828125f;
                    X *= k; Y *= k; z *= k;
                }
                if (jitter > 0f) {
                    // Break half-precision depth ties along the view ray (hash noise in [-1,1]).
                    int h = i * 0x9E3779B1; h ^= h >>> 15; h *= 0x85EBCA77; h ^= h >>> 13;
                    float r = ((h & 0xffff) / 32767.5f) - 1f;
                    float k = 1f + r * jitter * 0.00048828125f;   // 2^-11 = half-float relative step
                    X *= k; Y *= k; z *= k;
                }
                if (gl) { Y = -Y; z = -z; qy = -qy; qz = -qz; }
                int o = i * 4;
                pos[o] = Ktx2.half(X); pos[o + 1] = Ktx2.half(Y); pos[o + 2] = Ktx2.half(z); pos[o + 3] = Ktx2.half(a);
                rot[o] = Ktx2.half(qx); rot[o + 1] = Ktx2.half(qy); rot[o + 2] = Ktx2.half(qz); rot[o + 3] = Ktx2.half(qw);
                float s = Math.abs(z) / fpx * pix * scaleMul;
                if (gapFill > 0f && jump > 1f) s *= Math.min(4f, 1f + gapFill * (jump - 1f) * 0.5f);
                scl[o] = Ktx2.half(s); scl[o + 1] = Ktx2.half(s); scl[o + 2] = Ktx2.half(s * zScale); scl[o + 3] = zero;
                int c = rgb[i];
                col[o] = Ktx2.half(((c >> 16) & 0xff) / 255f);
                col[o + 1] = Ktx2.half(((c >> 8) & 0xff) / 255f);
                col[o + 2] = Ktx2.half((c & 0xff) / 255f);
                col[o + 3] = Ktx2.half(maskPx == null ? 0f : ((maskPx[i] >> 16) & 0xff) / 255f);
            }
        }
        byte[] ktx = Ktx2.rgba16fArray(gw, gh, new short[][]{pos, scl, rot, col});   // layer order: pos, scale, rotation, color

        float[] sorted = Arrays.copyOf(zs, zs.length);
        Arrays.sort(sorted);
        float pivotDepth = Math.max(2f, sorted[(int) (sorted.length * 0.2f)]);

        ByteBuffer b = ByteBuffer.allocate(0x38 + ktx.length + 4).order(ByteOrder.LITTLE_ENDIAN);
        b.put(new byte[]{'3', 'G', 'D', 'S'});
        b.putInt(6);                                   // version
        b.putFloat(focal35);                           // +0xb8 focal length (35mm equivalent)
        b.putInt(W);                                   // +0xbc width
        b.putInt(H);                                   // +0xc0 height
        b.putInt(n);                                   // +0xa8 Gaussian count
        b.putFloat(f(cfg, "pivot0", 0f));              // +0x90
        b.putFloat(f(cfg, "pivot2", 100f));            // +0x98
        b.putFloat(f(cfg, "pivot1", pivotDepth));      // +0x94 pivot depth
        b.putInt(1);                                   // +0xc4 orientation
        b.putFloat(f(cfg, "pivot3", 0f));              // +0x9c
        b.putInt((int) f(cfg, "pivot4", 1f));          // +0xa0
        b.putLong(ktx.length);
        b.put(ktx);
        b.putInt(0);                                   // no mask trailer

        // 1024^2 depth map in the same units as the scene.
        float[] depth = new float[DEPTH_SIZE * DEPTH_SIZE];
        for (int v = 0, i = 0; v < DEPTH_SIZE; v++)
            for (int u = 0; u < DEPTH_SIZE; u++, i++)
                depth[i] = sample(z518, S, (u + 0.5f) / DEPTH_SIZE * S - 0.5f, (v + 0.5f) / DEPTH_SIZE * S - 0.5f);

        Log.i(TAG, String.format("scene %dx%d src, grid %dx%d (%d gaussians), f35=%.1f fpx=%.0f pivot=%.2f axis=%s, %d bytes, %d ms",
                W, H, gw, gh, n, focal35, fpx, pivotDepth, gl ? "gl" : "cv", b.capacity(), System.currentTimeMillis() - t0));
        return new Result(b.array(), depth);
    }

    /** Replace in-between depths at discontinuities with the closer of the local min/max. */
    static float[] snapEdges(float[] m, int s, int r, float thresh) {
        float[] lo = new float[m.length], hi = new float[m.length], o = new float[m.length];
        // separable min/max filters
        float[] tlo = new float[m.length], thi = new float[m.length];
        for (int y = 0; y < s; y++) for (int x = 0; x < s; x++) {
            float a = Float.MAX_VALUE, b = -Float.MAX_VALUE;
            for (int k = Math.max(0, x - r); k <= Math.min(s - 1, x + r); k++) { float v = m[y * s + k]; if (v < a) a = v; if (v > b) b = v; }
            tlo[y * s + x] = a; thi[y * s + x] = b;
        }
        for (int y = 0; y < s; y++) for (int x = 0; x < s; x++) {
            float a = Float.MAX_VALUE, b = -Float.MAX_VALUE;
            for (int k = Math.max(0, y - r); k <= Math.min(s - 1, y + r); k++) { int i = k * s + x; if (tlo[i] < a) a = tlo[i]; if (thi[i] > b) b = thi[i]; }
            lo[y * s + x] = a; hi[y * s + x] = b;
        }
        for (int i = 0; i < m.length; i++) {
            float z = m[i];
            if ((hi[i] - lo[i]) / Math.max(z, 1e-6f) < thresh) { o[i] = z; continue; }
            o[i] = (z - lo[i]) < (hi[i] - z) ? lo[i] : hi[i];
        }
        return o;
    }

    private static float[] box3(float[] m, int s) {
        float[] o = new float[m.length];
        for (int y = 0; y < s; y++) {
            int y0 = Math.max(0, y - 1), y1 = Math.min(s - 1, y + 1);
            for (int x = 0; x < s; x++) {
                int x0 = Math.max(0, x - 1), x1 = Math.min(s - 1, x + 1);
                float sum = 0f; int c = 0;
                for (int yy = y0; yy <= y1; yy++) for (int xx = x0; xx <= x1; xx++) { sum += m[yy * s + xx]; c++; }
                o[y * s + x] = sum / c;
            }
        }
        return o;
    }

    private static float sample(float[] m, int s, float x, float y) {
        if (x < 0) x = 0; if (y < 0) y = 0;
        if (x > s - 1) x = s - 1; if (y > s - 1) y = s - 1;
        int x0 = (int) x, y0 = (int) y, x1 = Math.min(x0 + 1, s - 1), y1 = Math.min(y0 + 1, s - 1);
        float fx = x - x0, fy = y - y0;
        float a = m[y0 * s + x0] * (1 - fx) + m[y0 * s + x1] * fx;
        float c = m[y1 * s + x0] * (1 - fx) + m[y1 * s + x1] * fx;
        return a * (1 - fy) + c * fy;
    }
}
