package com.rezoss.zoomspoof;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.os.ParcelFileDescriptor;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.util.UUID;

/**
 * Samsung-first Zoom enhancer fallback, same contract as the Gen Video bridge:
 * the UN1CA AI app owns the key and the network call; Gallery only hands it an
 * upright JPEG and an output file descriptor.
 */
final class ZoomFallback {
    private static final String TAG = "ZoomExifSpoof";
    private static final Uri BRIDGE = Uri.parse("content://io.mesalabs.rezoss.qwen.image");
    private static final int MAX_EDGE = 3072;
    private static final String[] EXIF_COPY = {
        ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL, ExifInterface.TAG_SOFTWARE,
        ExifInterface.TAG_DATETIME, ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_DATETIME_DIGITIZED,
        ExifInterface.TAG_OFFSET_TIME, ExifInterface.TAG_OFFSET_TIME_ORIGINAL,
        ExifInterface.TAG_SUBSEC_TIME_ORIGINAL, ExifInterface.TAG_EXPOSURE_TIME, ExifInterface.TAG_F_NUMBER,
        ExifInterface.TAG_ISO_SPEED_RATINGS, ExifInterface.TAG_FOCAL_LENGTH,
        ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, ExifInterface.TAG_DIGITAL_ZOOM_RATIO,
        ExifInterface.TAG_WHITE_BALANCE, ExifInterface.TAG_FLASH,
        ExifInterface.TAG_GPS_LATITUDE, ExifInterface.TAG_GPS_LATITUDE_REF,
        ExifInterface.TAG_GPS_LONGITUDE, ExifInterface.TAG_GPS_LONGITUDE_REF,
        ExifInterface.TAG_GPS_ALTITUDE, ExifInterface.TAG_GPS_ALTITUDE_REF,
        ExifInterface.TAG_GPS_TIMESTAMP, ExifInterface.TAG_GPS_DATESTAMP,
    };

    private ZoomFallback() {}

    static Context context() throws Exception {
        Class<?> at = Class.forName("android.app.ActivityThread");
        return (Context) at.getMethod("currentApplication").invoke(null);
    }

    /** Returns the path of the enhanced JPEG, or null when the fallback is off/failed. */
    static String run(String original) throws Exception {
        Context ctx = context();
        if (ctx == null) return null;
        Bundle config;
        try {
            config = ctx.getContentResolver().call(BRIDGE, "config", null, null);
        } catch (Exception e) {
            Log.i(TAG, "fallback bridge unavailable: " + e);
            return null;
        }
        if (config == null || !config.getBoolean("enabled")) {
            Log.i(TAG, "fallback disabled in AI backend settings");
            return null;
        }

        File dir = new File(Environment.getExternalStorageDirectory(),
                "Android/media/com.sec.android.gallery3d/zoomspoof");
        if (!dir.isDirectory() && !dir.mkdirs()) return null;
        String base = new File(original).getName().replaceAll("\\.[^.]*$", "");
        String id = UUID.randomUUID().toString();
        File input = new File(dir, "in_" + id + ".jpg");
        File raw = new File(dir, "raw_" + id + ".img");
        File result = new File(dir, base + "_ZE_" + System.currentTimeMillis() + ".jpg");

        // Upright source, longest edge <= MAX_EDGE.
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(original, bounds);
        int orientation = new ExifInterface(original).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1);
        boolean swap = orientation >= 5 && orientation <= 8;
        int fullW = swap ? bounds.outHeight : bounds.outWidth, fullH = swap ? bounds.outWidth : bounds.outHeight;
        if (fullW <= 0 || fullH <= 0) return null;
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = 1;
        while (Math.max(fullW, fullH) / (opts.inSampleSize * 2) >= MAX_EDGE) opts.inSampleSize *= 2;
        Bitmap src = upright(BitmapFactory.decodeFile(original, opts), orientation);
        if (src == null) return null;
        float scale = Math.min(1f, (float) MAX_EDGE / Math.max(src.getWidth(), src.getHeight()));
        if (scale < 1f) src = Bitmap.createScaledBitmap(src, Math.round(src.getWidth() * scale), Math.round(src.getHeight() * scale), true);
        try (FileOutputStream os = new FileOutputStream(input)) { src.compress(Bitmap.CompressFormat.JPEG, 92, os); }
        int sentW = src.getWidth(), sentH = src.getHeight();
        src.recycle();

        try {
            Bundle args = new Bundle();
            ParcelFileDescriptor in = ParcelFileDescriptor.open(input, ParcelFileDescriptor.MODE_READ_ONLY);
            ParcelFileDescriptor out = ParcelFileDescriptor.open(raw, ParcelFileDescriptor.MODE_WRITE_ONLY
                    | ParcelFileDescriptor.MODE_CREATE | ParcelFileDescriptor.MODE_TRUNCATE);
            Bundle reply;
            try {
                args.putParcelable("input", in);
                args.putParcelable("output", out);
                args.putInt("width", sentW);
                args.putInt("height", sentH);
                Log.i(TAG, "fallback: sending " + sentW + "x" + sentH + " to AI backend");
                reply = ctx.getContentResolver().call(BRIDGE, "enhance", id, args);
            } finally {
                in.close();
                out.close();
            }
            if (reply == null || !reply.getBoolean("ok")) {
                Log.w(TAG, "fallback backend error: " + (reply == null ? "no reply" : reply.getString("error")));
                return null;
            }
            Bitmap enhanced = BitmapFactory.decodeFile(raw.getAbsolutePath());
            if (enhanced == null) {
                Log.w(TAG, "fallback: backend image could not be decoded");
                return null;
            }
            Log.i(TAG, "fallback: received " + enhanced.getWidth() + "x" + enhanced.getHeight() + ", scaling to " + fullW + "x" + fullH);
            Bitmap scaled = Bitmap.createScaledBitmap(enhanced, fullW, fullH, true);
            if (scaled != enhanced) enhanced.recycle();
            try (FileOutputStream os = new FileOutputStream(result)) { scaled.compress(Bitmap.CompressFormat.JPEG, 95, os); }
            scaled.recycle();
            copyExif(original, result.getAbsolutePath());
            return result.getAbsolutePath();
        } finally {
            input.delete();
            raw.delete();
        }
    }

    private static Bitmap upright(Bitmap b, int orientation) {
        if (b == null || orientation <= 1 || orientation > 8) return b;
        Matrix m = new Matrix();
        switch (orientation) {
            case 2: m.setScale(-1, 1); break;
            case 3: m.setRotate(180); break;
            case 4: m.setScale(1, -1); break;
            case 5: m.setRotate(90); m.postScale(-1, 1); break;
            case 6: m.setRotate(90); break;
            case 7: m.setRotate(-90); m.postScale(-1, 1); break;
            case 8: m.setRotate(-90); break;
            default: return b;
        }
        Bitmap r = Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), m, true);
        if (r != b) b.recycle();
        return r;
    }

    private static void copyExif(String from, String to) {
        try {
            ExifInterface src = new ExifInterface(from), dst = new ExifInterface(to);
            for (String tag : EXIF_COPY) {
                String v = src.getAttribute(tag);
                if (v != null) dst.setAttribute(tag, v);
            }
            dst.setAttribute(ExifInterface.TAG_ORIENTATION, "1");
            dst.setAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION, "AI-enhanced (UN1CA Zoom enhancer fallback)");
            dst.saveAttributes();
        } catch (Exception e) {
            Log.w(TAG, "fallback: EXIF copy failed: " + e);
        }
    }
}
