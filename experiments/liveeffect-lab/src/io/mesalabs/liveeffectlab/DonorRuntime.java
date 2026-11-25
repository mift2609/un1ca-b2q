// Copyright (c) 2026 Rezoss
// SPDX-License-Identifier: GPL-3.0-or-later
package io.mesalabs.liveeffectlab;

import android.content.Context;
import dalvik.system.DexClassLoader;
import java.io.*;
import java.lang.reflect.*;
import java.nio.*;
import java.nio.channels.FileChannel;
import java.security.MessageDigest;

/** Loads unmodified, build-pinned donor DEX; never loads installed system APKs. */
final class DonorRuntime {
    private static ClassLoader loader;
    static synchronized Class<?> type(Context context, String name) throws Exception {
        if (loader == null) {
            File code = new File(context.getCodeCacheDir(), "donor-v1");
            if (!code.isDirectory() && !code.mkdirs()) throw new IOException("Cannot create donor cache");
            File core = extract(context, code, "core-code.jar");
            File sprite = extract(context, code, "sprite-code.jar");
            loader = new DexClassLoader(core + File.pathSeparator + sprite, code.toString(),
                    context.getApplicationInfo().nativeLibraryDir, context.getClassLoader());
        }
        return Class.forName(name, true, loader);
    }
    private static File extract(Context c, File directory, String name) throws Exception {
        byte[] expected;
        try (InputStream in = c.getAssets().open(name)) { expected = digest(in); }
        File result = new File(directory, name);
        if (result.exists()) {
            try (InputStream in = new FileInputStream(result)) {
                if (!MessageDigest.isEqual(expected, digest(in))) throw new IOException("Donor cache digest mismatch");
            }
            if (result.canWrite()) throw new IOException("Donor DEX cache must be read-only");
            return result;
        }
        // Android dynamic-code policy: make the file read-only before writing via its open fd.
        try (InputStream in = c.getAssets().open(name); FileOutputStream out = new FileOutputStream(result)) {
            if (!result.setReadOnly()) throw new IOException("Cannot protect donor DEX");
            byte[] buffer = new byte[65536]; int n;
            while ((n = in.read(buffer)) != -1) out.write(buffer, 0, n);
            out.getFD().sync();
        }
        return result;
    }
    private static byte[] digest(InputStream in) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256"); byte[] bytes = new byte[65536]; int n;
        while ((n = in.read(bytes)) != -1) digest.update(bytes, 0, n);
        return digest.digest();
    }
    static Object call(Object target, String name, Class<?>[] types, Object... args) throws Exception {
        return target.getClass().getMethod(name, types).invoke(target, args);
    }
    static ByteBuffer scene(File file) throws Exception {
        long size = file.length();
        if (size < 16 || size > 128L * 1024 * 1024) throw new IOException("Scene size outside lab limit");
        ByteBuffer data = ByteBuffer.allocateDirect((int)size).order(ByteOrder.nativeOrder());
        try (FileChannel channel = new FileInputStream(file).getChannel()) {
            while (data.hasRemaining()) if (channel.read(data) < 0) throw new EOFException();
        }
        data.flip(); return data;
    }
    static void save(File file, ByteBuffer bytes) throws Exception {
        ByteBuffer copy = bytes.duplicate(); copy.rewind();
        try (FileOutputStream stream = new FileOutputStream(file); FileChannel channel = stream.getChannel()) {
            while (copy.hasRemaining()) channel.write(copy);
            stream.getFD().sync();
        }
    }
    static String error(Throwable error) {
        while (error instanceof InvocationTargetException && error.getCause() != null) error = error.getCause();
        return error.getClass().getSimpleName() + ": " + error.getMessage();
    }
}
