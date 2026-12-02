/*
 * Copyright (c) 2026 Rezoss
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package io.mesalabs.unica;

import android.app.Application;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.os.SystemProperties;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.Enumeration;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * ROM replacement for the MoseyGmsHook LSPosed module.
 *
 * Forces GMS Phenotype flag com.google.android.gms.nearby/45704091 (Nearby
 * Sharing external provider registry, needed for Mosey / Apple sharing) to true.
 *
 * Runs only in com.google.android.gms and com.google.android.gms.persistent.
 * It never loads in com.google.android.gms.unstable (DroidGuard), so Play
 * Integrity is unaffected. The obfuscated accessor is the only no-argument
 * boolean method in the base APK that references the flag-name string; the
 * match is cached per APK path, size and mtime.
 */
public final class MoseyGmsHooks {
    private static final String TAG = "UnicaMosey";
    private static final String GMS = "com.google.android.gms";
    private static final String FLAG = "45704091";
    private static final String CACHE = "unica_mosey_gate.cache";
    private static final String PROP = "persist.sys.unica.mosey_gms";
    private static boolean sDone;
    private static boolean sReported;

    private MoseyGmsHooks() {}

    /** Called from Instrumentation.newApplication(ClassLoader, String, Context). */
    public static void onNewApplication(Context context) {
        try {
            if (sDone || context == null) return;
            String process = Application.getProcessName();
            if (!GMS.equals(process) && !(GMS + ".persistent").equals(process)) return;
            if (!GMS.equals(context.getPackageName())) return;
            sDone = true;
            if (!SystemProperties.getBoolean(PROP, true)) {
                Log.i(TAG, "disabled by " + PROP);
                return;
            }
            install(context, process);
        } catch (Throwable t) {
            Log.w(TAG, "initialization failed: " + t);
        }
    }

    private static void install(Context context, String process) throws Throwable {
        ApplicationInfo ai = context.getApplicationInfo();
        File apk = new File(ai.sourceDir);
        String key = apk.getPath() + ":" + apk.length() + ":" + apk.lastModified();
        File cache = new File(context.getCacheDir(), CACHE);
        ClassLoader loader = context.getClassLoader();

        String[] gate = readCache(cache, key);
        boolean fromCache = gate != null;
        if (gate == null) {
            long start = System.currentTimeMillis();
            gate = findGate(apk);
            Log.i(TAG, "scan " + (System.currentTimeMillis() - start) + " ms process=" + process
                    + " result=" + (gate == null ? "none" : gate[0] + "." + gate[1]));
            if (gate == null) return;
            writeCache(cache, key + "\n" + gate[0] + "\n" + gate[1]);
        }

        Method target = loader.loadClass(gate[0]).getDeclaredMethod(gate[1]);
        if (target.getReturnType() != boolean.class) {
            Log.w(TAG, "unexpected accessor type; not hooking");
            return;
        }
        System.loadLibrary("unica_mosey");
        Method callback = MoseyGmsHooks.class.getDeclaredMethod("callback", Object[].class);
        Method backup = nativeHook(target, new MoseyGmsHooks(), callback);
        if (backup == null) {
            Log.w(TAG, "hook failed for " + gate[0] + "." + gate[1]);
            if (fromCache) cache.delete();
            return;
        }
        Log.i(TAG, "installed provider-registry gate " + gate[0] + "." + gate[1]
                + " process=" + process + (fromCache ? " (cached)" : ""));
    }

    /** LSPlant callback: replaces the flag accessor. */
    public Object callback(Object[] args) {
        if (!sReported) {
            sReported = true;
            Log.i(TAG, "flag " + FLAG + " effective=true");
        }
        return Boolean.TRUE;
    }

    private static native Method nativeHook(Method target, Object hooker, Method callback);

    // ---------------------------------------------------------------- cache

    private static String[] readCache(File cache, String key) {
        try (FileInputStream in = new FileInputStream(cache)) {
            byte[] buf = new byte[1024];
            int n = in.read(buf);
            if (n <= 0) return null;
            String[] parts = new String(buf, 0, n, StandardCharsets.UTF_8).split("\n");
            if (parts.length != 3 || !parts[0].equals(key)) return null;
            return new String[] {parts[1], parts[2]};
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void writeCache(File cache, String value) {
        try (FileOutputStream out = new FileOutputStream(cache)) {
            out.write(value.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) {
            Log.w(TAG, "cache write failed: " + t.getClass().getName());
        }
    }

    // ---------------------------------------------------------- dex scanner

    /** Returns {className, methodName} of the unique ()Z method using FLAG. */
    static String[] findGate(File apk) throws Exception {
        byte[] needle = FLAG.getBytes(StandardCharsets.US_ASCII);
        String[] result = null;
        try (ZipFile zip = new ZipFile(apk)) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry e = entries.nextElement();
                String name = e.getName();
                if (!name.startsWith("classes") || !name.endsWith(".dex") || name.indexOf('/') >= 0) continue;
                byte[] dex;
                try (InputStream in = zip.getInputStream(e)) {
                    dex = readAll(in, (int) Math.max(e.getSize(), 0));
                }
                if (indexOf(dex, needle) < 0) continue;
                String[] found = new Dex(dex).find(FLAG);
                if (found == null) continue;
                if (found.length == 0 || result != null) {
                    Log.w(TAG, "ambiguous accessor for " + FLAG + "; not hooking");
                    return null;
                }
                result = found;
            }
        }
        return result;
    }

    private static byte[] readAll(InputStream in, int hint) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream(hint > 0 ? hint : 1 << 20);
        byte[] buf = new byte[1 << 16];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        return out.toByteArray();
    }

    private static int indexOf(byte[] hay, byte[] needle) {
        outer:
        for (int i = 0, end = hay.length - needle.length; i <= end; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (hay[i + j] != needle[j]) continue outer;
            }
            return i;
        }
        return -1;
    }

    private static final class Dex {
        private final byte[] d;
        private int pos;

        Dex(byte[] data) { d = data; }

        private int u1(int o) { return d[o] & 0xff; }
        private int u2(int o) { return (d[o] & 0xff) | (d[o + 1] & 0xff) << 8; }
        private int u4(int o) { return u2(o) | u2(o + 2) << 16; }

        private int uleb() {
            int result = 0, shift = 0, b;
            do {
                b = d[pos++] & 0xff;
                result |= (b & 0x7f) << shift;
                shift += 7;
            } while ((b & 0x80) != 0);
            return result;
        }

        private String string(int idx) {
            int p = u4(u4(0x3c) + idx * 4);
            int len = 0, shift = 0, b;
            do {
                b = d[p++] & 0xff;
                len |= (b & 0x7f) << shift;
                shift += 7;
            } while ((b & 0x80) != 0);
            int start = p, end = start;
            while (d[end] != 0) end++;
            if (len == end - start) return new String(d, start, end - start, StandardCharsets.US_ASCII);
            return new String(d, start, end - start, StandardCharsets.UTF_8); // MUTF-8, good enough
        }

        private String type(int idx) { return string(u4(u4(0x44) + idx * 4)); }

        /** null: string absent; empty: ambiguous; else {class, method}. */
        String[] find(String flag) {
            int strings = u4(0x38);
            int target = -1;
            for (int i = 0; i < strings; i++) {
                if (flag.equals(string(i))) { target = i; break; }
            }
            if (target < 0) return null;
            int methodIds = u4(0x5c), protoIds = u4(0x4c);
            int classDefs = u4(0x64), classCount = u4(0x60);
            String[] result = null;
            for (int c = 0; c < classCount; c++) {
                int dataOff = u4(classDefs + c * 32 + 24);
                if (dataOff == 0) continue;
                pos = dataOff;
                int sf = uleb(), inf = uleb(), dm = uleb(), vm = uleb();
                for (int i = 0; i < sf + inf; i++) { uleb(); uleb(); }
                int midx = 0;
                for (int i = 0; i < dm + vm; i++) {
                    if (i == dm) midx = 0;
                    midx += uleb();
                    uleb(); // access flags
                    int codeOff = uleb();
                    if (codeOff == 0) continue;
                    if (!usesString(codeOff, target)) continue;
                    int m = methodIds + midx * 8;
                    String shorty = string(u4(protoIds + u2(m + 2) * 12));
                    if (!"Z".equals(shorty)) continue;
                    String cls = type(u2(m));
                    String name = string(u4(m + 4));
                    if (result != null) return new String[0];
                    result = new String[] {cls.substring(1, cls.length() - 1).replace('/', '.'), name};
                }
            }
            return result;
        }

        private boolean usesString(int codeOff, int target) {
            int size = u4(codeOff + 12);
            int base = codeOff + 16;
            int i = 0;
            while (i < size) {
                int unit = u2(base + i * 2);
                int op = unit & 0xff;
                if (op == 0x1a) {
                    if (u2(base + i * 2 + 2) == target) return true;
                } else if (op == 0x1b) {
                    if (u4(base + i * 2 + 2) == target) return true;
                }
                int w = width(unit, base + i * 2);
                if (w <= 0) return false;
                i += w;
            }
            return false;
        }

        /** Instruction width in 16-bit code units (dex format spec). */
        private int width(int unit, int off) {
            int op = unit & 0xff;
            if (op == 0x00) {
                switch (unit) {
                    case 0x0100: return u2(off + 2) * 2 + 4;          // packed-switch payload
                    case 0x0200: return u2(off + 2) * 4 + 2;          // sparse-switch payload
                    case 0x0300: {                                     // fill-array-data payload
                        long n = (long) u2(off + 2) * (u4(off + 4) & 0xffffffffL);
                        return (int) ((n + 1) / 2 + 4);
                    }
                    default: return 1;
                }
            }
            if (op <= 0x01) return 1;
            if (op == 0x02 || op == 0x05 || op == 0x08) return 2;
            if (op == 0x03 || op == 0x06 || op == 0x09) return 3;
            if (op <= 0x12) return 1;
            if (op == 0x13 || op == 0x15 || op == 0x16 || op == 0x19) return 2;
            if (op == 0x14 || op == 0x17) return 3;
            if (op == 0x18) return 5;
            if (op == 0x1a || op == 0x1c) return 2;
            if (op == 0x1b) return 3;
            if (op == 0x1d || op == 0x1e) return 1;
            if (op >= 0x1f && op <= 0x20) return 2;
            if (op == 0x21) return 1;
            if (op == 0x22 || op == 0x23) return 2;
            if (op >= 0x24 && op <= 0x26) return 3;
            if (op == 0x27 || op == 0x28) return 1;
            if (op == 0x29) return 2;
            if (op >= 0x2a && op <= 0x2c) return 3;
            if (op >= 0x2d && op <= 0x3d) return 2;
            if (op >= 0x3e && op <= 0x43) return 1;
            if (op >= 0x44 && op <= 0x6d) return 2;
            if (op >= 0x6e && op <= 0x72) return 3;
            if (op == 0x73) return 1;
            if (op >= 0x74 && op <= 0x78) return 3;
            if (op == 0x79 || op == 0x7a) return 1;
            if (op >= 0x7b && op <= 0x8f) return 1;
            if (op >= 0x90 && op <= 0xaf) return 2;
            if (op >= 0xb0 && op <= 0xcf) return 1;
            if (op >= 0xd0 && op <= 0xe2) return 2;
            if (op >= 0xe3 && op <= 0xf9) return 1;
            if (op == 0xfa || op == 0xfb) return 4;
            if (op == 0xfc || op == 0xfd) return 3;
            return 2; // 0xfe, 0xff
        }
    }
}
