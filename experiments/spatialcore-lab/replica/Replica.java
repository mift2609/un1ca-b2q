// Copyright (c) 2026 Rezoss
// SPDX-License-Identifier: GPL-3.0-or-later
//
// Offline replica of Samsung's Recompose (AGS) Gaussian renderer, reverse-engineered from the
// SPIR-V embedded in libarcsoft_ai_3d_photo_reconstruction.arcsoft.so, plus a desktop port of
// SpatialScene so scene settings can be swept without the phone.
//
//   java Replica.java build <photo.png> <depth.f32> <out-prefix> [key=value ...]
//   java Replica.java orbit <scene.3gds> <out-prefix> [frames=N] [step=deg] [key=float|half] ...
//
// Renderer (per frame): view = orbit about the scene pivot; EWA cov2D + 0.3 px dilation;
// radius = ceil(sigmaScale*sqrt(lambda1)); sort key = half(viewZ_gl) bitcast, sign-flipped,
// stable ascending (2-pass LSD radix on device) => back-to-front; alpha = min(.99, o*exp(power)),
// discard alpha < 1/255; premultiplied "over" onto black.
import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.*;

public class Replica {
    // ---------------------------------------------------------------- half floats
    static float h2f(int h) {
        int s = (h >>> 15) & 1, e = (h >>> 10) & 0x1f, m = h & 0x3ff;
        float v;
        if (e == 0) v = (float) (m * Math.pow(2, -24));
        else if (e == 31) v = m == 0 ? Float.POSITIVE_INFINITY : Float.NaN;
        else v = (float) ((1 + m / 1024.0) * Math.pow(2, e - 15));
        return s == 1 ? -v : v;
    }

    static int f2h(float f) {
        int bits = Float.floatToRawIntBits(f);
        int sign = (bits >>> 16) & 0x8000;
        int val = (bits & 0x7fffffff) + 0x1000;
        if (val >= 0x47800000) {
            if ((bits & 0x7fffffff) >= 0x47800000) {
                if (val < 0x7f800000) return sign | 0x7c00;
                return sign | 0x7c00 | ((bits & 0x007fffff) >>> 13);
            }
            return sign | 0x7bff;
        }
        if (val >= 0x38800000) return sign | ((val - 0x38000000) >>> 13);
        if (val < 0x33000000) return sign;
        val = (bits & 0x7fffffff) >>> 23;
        return sign | ((((bits & 0x7fffff) | 0x800000) + (0x800000 >>> (val - 102))) >>> (126 - val));
    }

    // ---------------------------------------------------------------- scene
    static final class Scene {
        int w, h, n; float focal35; float[] pivot = new float[3];
        float[] px, py, pz, op, sx, sy, sz, qx, qy, qz, qw, cr, cg, cb, mask;
    }

    static Scene read3gds(String path) throws IOException {
        ByteBuffer b = ByteBuffer.wrap(Files.readAllBytes(Paths.get(path))).order(ByteOrder.LITTLE_ENDIAN);
        if (b.getInt(0) != 0x53444733) throw new IOException("not 3GDS");
        Scene s = new Scene();
        s.focal35 = b.getFloat(8); s.w = b.getInt(12); s.h = b.getInt(16); s.n = b.getInt(20);
        s.pivot[0] = b.getFloat(24); s.pivot[2] = b.getFloat(28); s.pivot[1] = b.getFloat(32);
        int k = 0x38;
        // KTX2: level 0 offset at +80 from KTX start; layers contiguous (layerBytes = w*h*8).
        int gw = b.getInt(k + 20), gh = b.getInt(k + 24), layers = b.getInt(k + 32);
        long lvl = b.getLong(k + 80);
        int layerBytes = gw * gh * 8;
        float[][] L = new float[layers * 4][s.n];
        for (int l = 0; l < layers; l++) {
            int base = (int) (k + lvl) + l * layerBytes;
            for (int i = 0; i < s.n; i++)
                for (int c = 0; c < 4; c++) L[l * 4 + c][i] = h2f(b.getShort(base + (i * 4 + c) * 2) & 0xffff);
        }
        s.px = L[0]; s.py = L[1]; s.pz = L[2]; s.op = L[3];
        s.sx = L[4]; s.sy = L[5]; s.sz = L[6];               // layer1 = scales
        s.qx = L[8]; s.qy = L[9]; s.qz = L[10]; s.qw = L[11]; // layer2 = rotations (x,y,z,w)
        s.cr = L[12]; s.cg = L[13]; s.cb = L[14]; s.mask = L[15];
        return s;
    }

    // ---------------------------------------------------------------- scene builder (desktop port)
    static Map<String, String> kv(String[] a, int from) {
        Map<String, String> m = new HashMap<>();
        for (int i = from; i < a.length; i++) { int e = a[i].indexOf('='); if (e > 0) m.put(a[i].substring(0, e), a[i].substring(e + 1)); }
        return m;
    }
    static float f(Map<String, String> m, String k, float d) { return m.containsKey(k) ? Float.parseFloat(m.get(k)) : d; }

    /** depth.f32 = the device's 1024^2 scene depth (zNear..zFar of the dumping config). */
    static Scene build(BufferedImage img, float[] depth1024, Map<String, String> cfg) {
        int D = 1024;
        float srcNear = f(cfg, "srcznear", 2f), srcFar = f(cfg, "srczfar", 8f);
        float zNear = f(cfg, "znear", 2f), zFar = f(cfg, "zfar", 8f);
        int longSide = (int) f(cfg, "grid", 768);
        float scaleMul = f(cfg, "scale", 0.75f), zScale = f(cfg, "zscale", 0.6f), opacity = f(cfg, "opacity", 1f);
        float gapFill = f(cfg, "gapfill", 1f), edgeDrop = f(cfg, "edgedrop", 0f), focal35 = f(cfg, "focal", 23f);
        float layer = f(cfg, "layer", 0f);
        boolean flyPix = f(cfg, "flypix", 0f) != 0f;
        int flyRad = (int) f(cfg, "flyrad", 6f);              // 1024-map pixels (~3 at 518)
        float flyThresh = f(cfg, "flythresh", 0.06f);
        // Recover near-ness (0..1) from the dumped depth, then remap to the requested range.
        float sn = 1f / srcNear, sf = 1f / srcFar, dn = 1f / zNear, df = 1f / zFar;
        float[] z = new float[D * D];
        for (int i = 0; i < z.length; i++) {
            float near = Math.max(0f, Math.min(1f, (1f / depth1024[i] - sf) / (sn - sf)));
            z[i] = 1f / (df + near * (dn - df));
        }
        if (flyPix) z = snapEdges(z, D, flyRad, flyThresh);
        int W = img.getWidth(), H = img.getHeight(), gw, gh;
        if (W >= H) { gw = longSide; gh = Math.max(2, Math.round(longSide * (float) H / W)); }
        else { gh = longSide; gw = Math.max(2, Math.round(longSide * (float) W / H)); }
        int n = gw * gh;
        float fpx = (float) (Math.hypot(W, H) * focal35 / 43.266617), cx = W * 0.5f, cy = H * 0.5f, pix = (float) W / gw;
        Scene s = new Scene();
        s.w = W; s.h = H; s.n = n; s.focal35 = focal35;
        s.px = new float[n]; s.py = new float[n]; s.pz = new float[n]; s.op = new float[n];
        s.sx = new float[n]; s.sy = new float[n]; s.sz = new float[n];
        s.qx = new float[n]; s.qy = new float[n]; s.qz = new float[n]; s.qw = new float[n];
        s.cr = new float[n]; s.cg = new float[n]; s.cb = new float[n]; s.mask = new float[n];
        float[] zs = new float[n];
        for (int v = 0, i = 0; v < gh; v++) for (int u = 0; u < gw; u++, i++) {
            float x = (u + 0.5f) * W / gw, y = (v + 0.5f) * H / gh;
            zs[i] = sample(z, D, x / W * D - 0.5f, y / H * D - 0.5f);
            s.px[i] = (x - cx) / fpx * zs[i]; s.py[i] = (y - cy) / fpx * zs[i]; s.pz[i] = zs[i];
            int c = img.getRGB(Math.min(W - 1, (int) x), Math.min(H - 1, (int) y));
            s.cr[i] = ((c >> 16) & 255) / 255f; s.cg[i] = ((c >> 8) & 255) / 255f; s.cb[i] = (c & 255) / 255f;
        }
        for (int v = 0, i = 0; v < gh; v++) for (int u = 0; u < gw; u++, i++) {
            int ir = u + 1 < gw ? i + 1 : i, il = u > 0 ? i - 1 : i, id = v + 1 < gh ? i + gw : i, iu = v > 0 ? i - gw : i;
            float jump = Math.max(Math.abs(zs[ir] - zs[il]), Math.abs(zs[id] - zs[iu])) / Math.max(zs[i] * pix / fpx * 2f, 1e-6f);
            float sc = zs[i] / fpx * pix * scaleMul;
            if (gapFill > 0f && jump > 1f) sc *= Math.min(4f, 1f + gapFill * (jump - 1f) * 0.5f);
            float a = opacity;
            if (edgeDrop > 0f && jump > edgeDrop) a = 0f;            // remove flying pixels at depth edges
            s.op[i] = a; s.sx[i] = sc; s.sy[i] = sc; s.sz[i] = sc * zScale; s.qw[i] = 1f;
            if (layer > 0f) {
                float k = 1f + (((u & 1) * 2 + (v & 1)) - 1.5f) * layer * 0.00048828125f;
                s.px[i] *= k; s.py[i] *= k; s.pz[i] *= k;
            }
        }
        float[] sorted = Arrays.copyOf(zs, n); Arrays.sort(sorted);
        s.pivot[0] = 0; s.pivot[1] = Math.max(2f, sorted[(int) (n * 0.2f)]); s.pivot[2] = 100f;
        // Quantize exactly like the 3GDS half4 storage.
        for (float[] arr : new float[][]{s.px, s.py, s.pz, s.op, s.sx, s.sy, s.sz, s.cr, s.cg, s.cb})
            for (int i = 0; i < n; i++) arr[i] = h2f(f2h(arr[i]));
        return s;
    }

    static float[] snapEdges(float[] m, int s, int r, float thresh) {
        float[] lo = new float[m.length], hi = new float[m.length], o = new float[m.length], tlo = new float[m.length], thi = new float[m.length];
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
            o[i] = (hi[i] - lo[i]) / Math.max(z, 1e-6f) < thresh ? z : ((z - lo[i]) < (hi[i] - z) ? lo[i] : hi[i]);
        }
        return o;
    }

    static float sample(float[] m, int s, float x, float y) {
        x = Math.max(0, Math.min(s - 1, x)); y = Math.max(0, Math.min(s - 1, y));
        int x0 = (int) x, y0 = (int) y, x1 = Math.min(x0 + 1, s - 1), y1 = Math.min(y0 + 1, s - 1);
        float fx = x - x0, fy = y - y0;
        return (m[y0 * s + x0] * (1 - fx) + m[y0 * s + x1] * fx) * (1 - fy) + (m[y1 * s + x0] * (1 - fx) + m[y1 * s + x1] * fx) * fy;
    }

    // ---------------------------------------------------------------- renderer
    static final class Cam { float[] R = new float[9]; float[] c = new float[3]; float fx, fy, cx, cy; int W, H; }

    /** Orbit: yaw/pitch (deg) about a pivot on the optical axis at distance pivotZ (cv frame). */
    static float dolly = 0f;   // fraction of the pivot distance the camera moves forward
    static Cam orbit(Scene s, int W, int H, float yawDeg, float pitchDeg) {
        Cam k = new Cam(); k.W = W; k.H = H;
        float fpx = (float) (Math.hypot(s.w, s.h) * s.focal35 / 43.266617) * W / s.w;
        k.fx = k.fy = fpx; k.cx = W * 0.5f; k.cy = H * 0.5f;
        double y = Math.toRadians(yawDeg), p = Math.toRadians(pitchDeg);
        // world->camera rotation R = Rx(p) * Ry(y); camera centre rotates about the pivot.
        double cy_ = Math.cos(y), sy = Math.sin(y), cp = Math.cos(p), sp = Math.sin(p);
        double[] Ry = {cy_, 0, -sy, 0, 1, 0, sy, 0, cy_};
        double[] Rx = {1, 0, 0, 0, cp, sp, 0, -sp, cp};
        double[] R = mul(Rx, Ry);
        for (int i = 0; i < 9; i++) k.R[i] = (float) R[i];
        float pz = s.pivot[1];
        // c = pivot - R^T * (0,0,pz)
        k.c[0] = (float) (0 - (R[6] * pz)); k.c[1] = (float) (0 - (R[7] * pz)); k.c[2] = (float) (pz - (R[8] * pz));
        for (int a = 0; a < 3; a++) k.c[a] += (float) (R[6 + a] * pz * dolly);
        return k;
    }

    static double[] mul(double[] a, double[] b) {
        double[] r = new double[9];
        for (int i = 0; i < 3; i++) for (int j = 0; j < 3; j++) for (int t = 0; t < 3; t++) r[i * 3 + j] += a[i * 3 + t] * b[t * 3 + j];
        return r;
    }

    static int coarseBits = 16;   // simulate a sort that only resolves the top N key bits
    static boolean shuffleTies = false;   // simulate an unstable sort (ties reordered every frame)
    static java.util.Random rng = new java.util.Random(1);
    static float[] render(Scene s, Cam k, boolean halfKeys, float sigmaScale) {
        int n = s.n, W = k.W, H = k.H;
        float[] tz = new float[n], u = new float[n], v = new float[n], ca = new float[n], cbb = new float[n], cc = new float[n];
        int[] rad = new int[n]; boolean[] vis = new boolean[n];
        float tanx = (float) (k.cx / k.fx), tany = (float) (k.cy / k.fy);
        float[] R = k.R;
        for (int i = 0; i < n; i++) {
            if (s.op[i] <= 0f) continue;
            float wx = s.px[i] - k.c[0], wy = s.py[i] - k.c[1], wz = s.pz[i] - k.c[2];
            float x = R[0] * wx + R[1] * wy + R[2] * wz, y = R[3] * wx + R[4] * wy + R[5] * wz, z = R[6] * wx + R[7] * wy + R[8] * wz;
            if (z < 0.1f) continue;
            tz[i] = z;
            u[i] = k.fx * x / z + k.cx; v[i] = k.fy * y / z + k.cy;
            // 3D covariance from scale + quaternion (x,y,z,w)
            float qx = s.qx[i], qy = s.qy[i], qz = s.qz[i], qw = s.qw[i];
            float ql = (float) Math.sqrt(qx * qx + qy * qy + qz * qz + qw * qw); if (ql > 1e-8f) { qx /= ql; qy /= ql; qz /= ql; qw /= ql; }
            float[] M = {
                (1 - 2 * (qy * qy + qz * qz)), 2 * (qx * qy - qw * qz), 2 * (qx * qz + qw * qy),
                2 * (qx * qy + qw * qz), (1 - 2 * (qx * qx + qz * qz)), 2 * (qy * qz - qw * qx),
                2 * (qx * qz - qw * qy), 2 * (qy * qz + qw * qx), (1 - 2 * (qx * qx + qy * qy))};
            float s0 = Math.max(s.sx[i], 1e-4f), s1 = Math.max(s.sy[i], 1e-4f), s2 = Math.max(s.sz[i], 1e-4f);
            for (int r = 0; r < 3; r++) { M[r * 3] *= s0; M[r * 3 + 1] *= s1; M[r * 3 + 2] *= s2; }
            // Sigma = M M^T, then camera frame: Sc = R Sigma R^T  -> T = R M, Sc = T T^T
            float[] T = new float[9];
            for (int r = 0; r < 3; r++) for (int c = 0; c < 3; c++) T[r * 3 + c] = R[r * 3] * M[c] + R[r * 3 + 1] * M[3 + c] + R[r * 3 + 2] * M[6 + c];
            float lx = Math.max(-1.3f * tanx, Math.min(1.3f * tanx, x / z)), ly = Math.max(-1.3f * tany, Math.min(1.3f * tany, y / z));
            float j00 = k.fx / z, j02 = -k.fx * lx / z, j11 = k.fy / z, j12 = -k.fy * ly / z;
            // A = J T (2x3)
            float a0 = j00 * T[0] + j02 * T[6], a1 = j00 * T[1] + j02 * T[7], a2 = j00 * T[2] + j02 * T[8];
            float b0 = j11 * T[3] + j12 * T[6], b1 = j11 * T[4] + j12 * T[7], b2 = j11 * T[5] + j12 * T[8];
            float c00 = a0 * a0 + a1 * a1 + a2 * a2 + 0.3f, c01 = a0 * b0 + a1 * b1 + a2 * b2, c11 = b0 * b0 + b1 * b1 + b2 * b2 + 0.3f;
            float det = c00 * c11 - c01 * c01;
            if (det <= 1e-8f) continue;
            float inv = 1f / det;
            ca[i] = -0.5f * c11 * inv; cbb[i] = -0.5f * -c01 * inv; cc[i] = -0.5f * c00 * inv;
            float mid = 0.5f * (c00 + c11), lam = mid + (float) Math.sqrt(Math.max(1e-4f, mid * mid - det));
            rad[i] = (int) Math.ceil(sigmaScale * Math.sqrt(Math.max(lam, 1e-4f)));
            vis[i] = true;
        }
        // Sort: back to front.
        Integer[] idx;
        int cnt = 0; for (boolean b : vis) if (b) cnt++;
        int[] order = new int[cnt];
        if (halfKeys) {
            // key = half(viewZ_gl = -z), sign-flip -> ascending == farthest first. Stable counting sort.
            int[] key = new int[n]; int[] hist = new int[65537];
            for (int i = 0; i < n; i++) if (vis[i]) {
                int hb = f2h(-tz[i]) & 0xffff;
                key[i] = (hb & 0x8000) != 0 ? (hb ^ 0xffff) : (hb ^ 0x8000);
                if (coarseBits < 16) key[i] = (key[i] >>> (16 - coarseBits)) << (16 - coarseBits);
                hist[key[i] + 1]++;
            }
            for (int i = 1; i < hist.length; i++) hist[i] += hist[i - 1];
            int[] start = hist.clone();
            for (int i = 0; i < n; i++) if (vis[i]) order[hist[key[i]]++] = i;
            if (shuffleTies) {
                for (int kb = 0; kb < 65536; kb++) {
                    int a0 = start[kb], a1 = hist[kb];
                    for (int t = a1 - 1; t > a0; t--) { int r = a0 + rng.nextInt(t - a0 + 1); int tmp = order[t]; order[t] = order[r]; order[r] = tmp; }
                }
            }
        } else {
            idx = new Integer[cnt]; int j = 0; for (int i = 0; i < n; i++) if (vis[i]) idx[j++] = i;
            Arrays.sort(idx, (a, b) -> Float.compare(tz[b], tz[a]));
            for (int i = 0; i < cnt; i++) order[i] = idx[i];
        }
        float[] img = new float[W * H * 3];
        for (int oi = 0; oi < cnt; oi++) {
            int i = order[oi];
            int r = rad[i], x0 = Math.max(0, (int) Math.floor(u[i] - r)), x1 = Math.min(W - 1, (int) Math.ceil(u[i] + r));
            int y0 = Math.max(0, (int) Math.floor(v[i] - r)), y1 = Math.min(H - 1, (int) Math.ceil(v[i] + r));
            float o = s.op[i], cr = s.cr[i], cg = s.cg[i], cb = s.cb[i];
            for (int yy = y0; yy <= y1; yy++) {
                float dy = yy + 0.5f - v[i];
                for (int xx = x0; xx <= x1; xx++) {
                    float dx = xx + 0.5f - u[i];
                    float power = ca[i] * dx * dx + 2f * cbb[i] * dx * dy + cc[i] * dy * dy;
                    if (power > 0f) continue;
                    float a = Math.min(0.99f, o * (float) Math.exp(power));
                    if (a < 1f / 255f) continue;
                    int p = (yy * W + xx) * 3;
                    img[p] = cr * a + img[p] * (1 - a); img[p + 1] = cg * a + img[p + 1] * (1 - a); img[p + 2] = cb * a + img[p + 2] * (1 - a);
                }
            }
        }
        return img;
    }

    static void png(float[] img, int W, int H, String path) throws IOException {
        BufferedImage bi = new BufferedImage(W, H, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < H; y++) for (int x = 0; x < W; x++) {
            int p = (y * W + x) * 3;
            int r = (int) Math.max(0, Math.min(255, img[p] * 255 + 0.5f)), g = (int) Math.max(0, Math.min(255, img[p + 1] * 255 + 0.5f)), b = (int) Math.max(0, Math.min(255, img[p + 2] * 255 + 0.5f));
            bi.setRGB(x, y, (r << 16) | (g << 8) | b);
        }
        ImageIO.write(bi, "png", new File(path));
    }

    /** Orbit sweep + flicker metric (mean |f(t+1) - 2 f(t) + f(t-1)| in 0..255, and % pixels > 24). */
    static void orbitRun(Scene s, String out, Map<String, String> cfg) throws IOException {
        int frames = (int) f(cfg, "frames", 21);
        float step = f(cfg, "step", 0.15f), sigma = f(cfg, "sigma", 3f), pitch = f(cfg, "pitch", 0f);
        boolean half = !"float".equals(cfg.getOrDefault("key", "half"));
        int W = (int) f(cfg, "w", s.w / 2), H = Math.round(W * (float) s.h / s.w);
        float[][] f = new float[frames][];
        for (int t = 0; t < frames; t++) {
            float yaw = f(cfg, "yaw", 0f) - step * (frames - 1) / 2f + t * step;
            f[t] = render(s, orbit(s, W, H, yaw, pitch), half, sigma);
            if (t == 0 || t == frames / 2 || cfg.containsKey("allframes")) png(f[t], W, H, String.format("%s_%02d.png", out, t));
        }
        double sum = 0; long big = 0, total = 0;
        float[] heat = new float[W * H];
        for (int t = 1; t < frames - 1; t++) for (int p = 0; p < W * H; p++) {
            float d = 0;
            for (int c = 0; c < 3; c++) d += Math.abs(f[t + 1][p * 3 + c] - 2 * f[t][p * 3 + c] + f[t - 1][p * 3 + c]);
            d = d / 3f * 255f; sum += d; total++; if (d > 24f) big++; heat[p] += d;
        }
        float[] hm = new float[W * H * 3];
        for (int p = 0; p < W * H; p++) { float v = Math.min(1f, heat[p] / (frames - 2) / 32f); hm[p * 3] = v; hm[p * 3 + 1] = v * 0.3f; }
        png(hm, W, H, out + "_flicker.png");
        System.out.printf(Locale.US, "%s: n=%d key=%s sigma=%.1f  flicker mean=%.3f  >24: %.3f%%%n", out, s.n, half ? "half" : "float", sigma, sum / total, 100.0 * big / total);
    }

    public static void main(String[] a) throws Exception {
        Map<String, String> cfg = kv(a, 3);
        coarseBits = (int) f(cfg, "bits", 16);
        shuffleTies = cfg.containsKey("shuffle");
        dolly = f(cfg, "dolly", 0f);
        if (a[0].equals("orbit")) {
            orbitRun(read3gds(a[1]), a[2], cfg);
        } else if (a[0].equals("build")) {
            BufferedImage img = ImageIO.read(new File(a[1]));
            ByteBuffer d = ByteBuffer.wrap(Files.readAllBytes(Paths.get(a[2]))).order(ByteOrder.LITTLE_ENDIAN);
            float[] depth = new float[1024 * 1024]; d.asFloatBuffer().get(depth);
            Scene s = build(img, depth, cfg);
            orbitRun(s, a[3], cfg);
        }
    }
}
