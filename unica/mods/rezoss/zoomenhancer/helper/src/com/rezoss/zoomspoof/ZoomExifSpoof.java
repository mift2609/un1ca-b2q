package com.rezoss.zoomspoof;

import android.media.ExifInterface;
import android.os.Environment;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.util.Arrays;
import java.util.Comparator;

/**
 * Zoom enhancer on S23U: PhotoRemasterService only accepts photos whose EXIF
 * Model/Software belong to S25/S26/S27 devices. For Zoom enhancer requests
 * (remaster type 33) this hands PRS the path of a temporary copy whose EXIF
 * APP1 segment has "S23 Ultra" -> "S25 Ultra" and "S918" -> "S938"
 * (same-length, in place). The original photo is never modified; PRS keeps
 * decoding pixels from the original content URI.
 */
public final class ZoomExifSpoof {
    private static final String TAG = "ZoomExifSpoof";
    private static final int ZOOM_ENHANCER_TYPE = 33;
    private static final double MIN_ZOOM = 30.0;     // PRS 9.5 PA3 range: 30x..100x
    private static final double MAX_ZOOM = 100.0;
    private static final int KEEP_FILES = 15;

    private static final byte[][] FROM = {
            "S23 Ultra".getBytes(), "S918".getBytes()};
    private static final byte[][] TO = {
            "S25 Ultra".getBytes(), "S938".getBytes()};

    private ZoomExifSpoof() {
    }

    /** Hook for SemRemasterManagerCompat.detectImage(uri, path, date, includeList). */
    public static String forDetect(String path, String includeList) {
        sOverridePath = null;
        try {
            if (includeList == null || !includeList.matches(".*\\b33\\b.*")) {
                return path;
            }
            return prepare(path);
        } catch (Throwable t) {
            Log.w(TAG, "forDetect failed", t);
            return path;
        }
    }

    private static volatile String sOrigPath;
    private static volatile String sOverridePath;

    /** Hook for SemRemasterManagerCompat.processImage(uri, path, date, mode, type). */
    public static String forProcess(String path, long type) {
        sOverridePath = null;
        sOrigPath = null;
        try {
            // Gallery's on-demand Zoom enhancer calls with type 0 (the item itself is tagged 33).
            if (type != ZOOM_ENHANCER_TYPE && type != 0) {
                return path;
            }
            String spoofed = prepare(path);
            if (spoofed != null && !spoofed.equals(path)) {
                sOrigPath = path;   // qualifying S23U 30x-100x photo: eligible for the fallback
                Log.i(TAG, "process: type " + type + " qualifies for Zoom enhancer fallback");
            }
            return spoofed;
        } catch (Throwable t) {
            Log.w(TAG, "forProcess failed", t);
            return path;
        }
    }

    /** Hook at the end of processImage: Samsung failed on type 33 -> try the ROM AI backend. */
    public static boolean afterProcess(boolean ok, long type) {
        if (ok || (type != ZOOM_ENHANCER_TYPE && type != 0) || sOrigPath == null) return ok;
        Log.i(TAG, "Samsung processing failed; trying UN1CA AI fallback");
        try {
            String out = ZoomFallback.run(sOrigPath);
            if (out != null) {
                sOverridePath = out;
                Log.i(TAG, "fallback result: " + out);
                return true;
            }
        } catch (Throwable t) {
            Log.w(TAG, "fallback failed", t);
        }
        return false;
    }

    /** Hook at the start of getParameter(int): serve the fallback result to RemasterHelper. */
    public static String overrideParam(int key) {
        String out = sOverridePath;
        if (out == null) return null;
        if (key == 1003) return out;           // full path revitalized
        if (key == 2201) return "33";          // enum enhance type
        return null;
    }

    private static String prepare(String path) throws Exception {
        if (path == null) {
            return path;
        }
        String lower = path.toLowerCase();
        if (!lower.endsWith(".jpg") && !lower.endsWith(".jpeg")) {
            return path;
        }
        File src = new File(path);
        if (!src.isFile()) {
            return path;
        }

        ExifInterface exif = new ExifInterface(path);
        String model = exif.getAttribute(ExifInterface.TAG_MODEL);
        String software = exif.getAttribute(ExifInterface.TAG_SOFTWARE);
        boolean isS23u = (model != null && (model.contains("S23 Ultra") || model.contains("S918")))
                || (software != null && software.startsWith("S918"));
        if (!isS23u) {
            return path;
        }
        // S23U writes the lens' native 35mm focal (13/23/69/230) and puts the
        // total zoom in DigitalZoomRatio; PRS derives zoom from focal35/23 only.
        double focal35 = exif.getAttributeDouble(ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, 0.0d);
        double digital = exif.getAttributeDouble(ExifInterface.TAG_DIGITAL_ZOOM_RATIO, 0.0d);
        double zoom = Math.max(focal35 / 23.0d, digital);
        int spoofFocal35 = (int) Math.round(23.0d * zoom);
        Log.i(TAG, "candidate focal35=" + focal35 + " digital=" + digital + " zoom=" + zoom + ": " + path);
        if (zoom < MIN_ZOOM || zoom > MAX_ZOOM) {
            Log.i(TAG, "skip, zoom " + zoom + " outside " + MIN_ZOOM + ".." + MAX_ZOOM + ": " + path);
            return path;
        }

        File dir = new File(Environment.getExternalStorageDirectory(),
                "Android/media/com.sec.android.gallery3d/zoomspoof");
        if (!dir.isDirectory() && !dir.mkdirs()) {
            Log.w(TAG, "cannot create " + dir);
            return path;
        }
        File nomedia = new File(dir, ".nomedia");
        if (!nomedia.exists()) {
            nomedia.createNewFile();
        }

        File dst = new File(dir, src.getName());
        if (!(dst.isFile() && dst.length() == src.length()
                && dst.lastModified() >= src.lastModified())) {
            copy(src, dst);
            int patched = patchExif(dst, spoofFocal35);
            if (patched == 0) {
                dst.delete();
                Log.w(TAG, "no EXIF match, using original: " + path);
                return path;
            }
            Log.i(TAG, "spoofed " + patched + " field(s), zoom " + zoom + ": " + path + " -> " + dst);
            trim(dir);
        }
        return dst.getAbsolutePath();
    }

    private static void copy(File src, File dst) throws Exception {
        InputStream in = new FileInputStream(src);
        try {
            OutputStream out = new FileOutputStream(dst);
            try {
                byte[] buf = new byte[1 << 16];
                int n;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                }
            } finally {
                out.close();
            }
        } finally {
            in.close();
        }
    }

    /** Patches same-length strings (and FocalLengthIn35mmFilm) inside the JPEG APP1 "Exif" segment only. */
    private static int patchExif(File f, int focal35) throws Exception {
        RandomAccessFile raf = new RandomAccessFile(f, "rw");
        try {
            if (raf.readUnsignedShort() != 0xFFD8) {
                return 0;
            }
            int count = 0;
            long pos = 2;
            while (pos + 4 < raf.length()) {
                raf.seek(pos);
                int marker = raf.readUnsignedShort();
                if ((marker & 0xFF00) != 0xFF00 || marker == 0xFFDA) {
                    break; // not a marker / start of scan
                }
                int len = raf.readUnsignedShort();
                long segStart = pos + 4;
                int segLen = len - 2;
                if (marker == 0xFFE1 && segLen > 6) {
                    byte[] seg = new byte[segLen];
                    raf.readFully(seg);
                    if (seg[0] == 'E' && seg[1] == 'x' && seg[2] == 'i' && seg[3] == 'f') {
                        int c = replaceAll(seg);
                        if (c > 0 && setFocal35(seg, focal35)) {
                            c++;
                        }
                        if (c > 0) {
                            raf.seek(segStart);
                            raf.write(seg);
                            count += c;
                        }
                    }
                }
                pos = segStart + segLen;
            }
            return count;
        } finally {
            raf.close();
        }
    }

    /** seg starts with "Exif\0\0"; TIFF header at offset 6. Writes tag 0xA405 (SHORT) in the Exif IFD. */
    private static boolean setFocal35(byte[] seg, int value) {
        if (value <= 0 || value > 0xFFFF || seg.length < 14) {
            return false;
        }
        final int t = 6;
        boolean le = seg[t] == 'I' && seg[t + 1] == 'I';
        int ifd0 = u32(seg, t + 4, le);
        int exifIfd = findTag(seg, t, ifd0, 0x8769, le);
        if (exifIfd < 0) {
            return false;
        }
        int exifOff = u32(seg, t + exifIfd + 8, le);
        int entry = findTag(seg, t, exifOff, 0xA405, le);
        if (entry < 0 || u16(seg, t + entry + 2, le) != 3) {
            return false;
        }
        int vo = t + entry + 8;
        if (le) {
            seg[vo] = (byte) value;
            seg[vo + 1] = (byte) (value >> 8);
        } else {
            seg[vo] = (byte) (value >> 8);
            seg[vo + 1] = (byte) value;
        }
        return true;
    }

    /** Returns the TIFF-relative offset of the IFD entry for tag, or -1. */
    private static int findTag(byte[] seg, int t, int ifdOff, int tag, boolean le) {
        if (ifdOff <= 0 || t + ifdOff + 2 > seg.length) {
            return -1;
        }
        int n = u16(seg, t + ifdOff, le);
        for (int i = 0; i < n; i++) {
            int e = ifdOff + 2 + 12 * i;
            if (t + e + 12 > seg.length) {
                return -1;
            }
            if (u16(seg, t + e, le) == tag) {
                return e;
            }
        }
        return -1;
    }

    private static int u16(byte[] b, int o, boolean le) {
        return le ? ((b[o] & 0xFF) | (b[o + 1] & 0xFF) << 8) : ((b[o] & 0xFF) << 8 | (b[o + 1] & 0xFF));
    }

    private static int u32(byte[] b, int o, boolean le) {
        return le ? ((b[o] & 0xFF) | (b[o + 1] & 0xFF) << 8 | (b[o + 2] & 0xFF) << 16 | (b[o + 3] & 0xFF) << 24)
                : ((b[o] & 0xFF) << 24 | (b[o + 1] & 0xFF) << 16 | (b[o + 2] & 0xFF) << 8 | (b[o + 3] & 0xFF));
    }

    private static int replaceAll(byte[] seg) {
        int count = 0;
        for (int k = 0; k < FROM.length; k++) {
            byte[] from = FROM[k];
            byte[] to = TO[k];
            outer:
            for (int i = 0; i + from.length <= seg.length; i++) {
                for (int j = 0; j < from.length; j++) {
                    if (seg[i + j] != from[j]) {
                        continue outer;
                    }
                }
                System.arraycopy(to, 0, seg, i, to.length);
                count++;
                i += from.length - 1;
            }
        }
        return count;
    }

    private static void trim(File dir) {
        File[] files = dir.listFiles();
        if (files == null || files.length <= KEEP_FILES + 1) {
            return;
        }
        Arrays.sort(files, new Comparator<File>() {
            @Override
            public int compare(File a, File b) {
                return Long.compare(b.lastModified(), a.lastModified());
            }
        });
        int kept = 0;
        for (File f : files) {
            if (f.getName().equals(".nomedia")) {
                continue;
            }
            if (++kept > KEEP_FILES) {
                f.delete();
            }
        }
    }
}
