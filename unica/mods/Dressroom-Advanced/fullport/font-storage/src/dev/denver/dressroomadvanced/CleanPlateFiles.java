package dev.denver.dressroomadvanced;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Bundle;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.util.UUID;

/** Stores a user-prepared, wallpaper-aligned clean plate in the provider's private blob store. */
final class CleanPlateFiles {
    private static final int MAX_BYTES = 16 * 1024 * 1024;
    private static final long MAX_PIXELS = 8L * 1024 * 1024;
    private CleanPlateFiles() {}

    private static SharedPreferences tickets(Context context) {
        return context.getSharedPreferences("experimental_live_effect", Context.MODE_PRIVATE);
    }

    static synchronized Bundle begin(Context context, int expectedWidth, int expectedHeight) {
        if (!validDimensions(expectedWidth, expectedHeight))
            throw new IllegalArgumentException("Invalid subject mask dimensions");
        String token = UUID.randomUUID().toString();
        if (!tickets(context).edit().clear().putString("token", token)
                .putInt("width", expectedWidth).putInt("height", expectedHeight)
                .putLong("expires", System.currentTimeMillis() + 30 * 60_000L).commit())
            throw new IllegalStateException("Could not open clean plate picker");
        Bundle result = new Bundle();
        result.putString("token", token);
        return result;
    }

    static synchronized boolean valid(Context context, String token) {
        SharedPreferences prefs = tickets(context);
        return token != null && token.equals(prefs.getString("token", null))
                && System.currentTimeMillis() < prefs.getLong("expires", 0)
                && !prefs.getBoolean("done", false);
    }

    static Uri resultUri(String token) {
        return SettingsProvider.URI.buildUpon().appendPath("clean-plate-pick").appendPath(token).build();
    }

    static synchronized void complete(Context context, String token, Bundle result) {
        if (!valid(context, token)) return;
        if (!tickets(context).edit().putBoolean("done", true)
                .putString("cleanPlateRef", result.getString("cleanPlateRef", ""))
                .putString("error", result.getString("error", "")).commit()) return;
        context.getContentResolver().notifyChange(resultUri(token), null);
    }

    static synchronized Bundle result(Context context, String token) {
        Bundle result = new Bundle();
        SharedPreferences prefs = tickets(context);
        if (token == null || !token.equals(prefs.getString("token", null))) return result;
        result.putBoolean("done", prefs.getBoolean("done", false));
        result.putString("cleanPlateRef", prefs.getString("cleanPlateRef", ""));
        result.putString("error", prefs.getString("error", ""));
        return result;
    }

    static Bundle importPlate(Context context, Uri uri, int expectedWidth, int expectedHeight) throws Exception {
        if (!validDimensions(expectedWidth, expectedHeight))
            throw new IOException("Invalid subject mask dimensions");
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        try (InputStream input = context.getContentResolver().openInputStream(uri)) {
            if (input == null) throw new IOException("Could not read clean plate");
            BitmapFactory.decodeStream(input, null, bounds);
        }
        int width = bounds.outWidth, height = bounds.outHeight;
        if (width <= 0 || height <= 0 || width > 32768 || height > 32768)
            throw new IOException("Invalid clean plate dimensions");
        double expectedAspect = (double) expectedWidth / expectedHeight;
        double aspect = (double) width / height;
        if (Math.abs(aspect / expectedAspect - 1d) > .01d)
            throw new IOException("Clean plate aspect ratio must match the wallpaper within 1%");
        long pixels = (long) width * height;
        int sample = 1;
        while (pixels / ((long) sample * sample) > MAX_PIXELS) sample *= 2;
        BitmapFactory.Options decode = new BitmapFactory.Options();
        decode.inSampleSize = sample;
        Bitmap bitmap;
        try (InputStream input = context.getContentResolver().openInputStream(uri)) {
            if (input == null) throw new IOException("Could not read clean plate");
            bitmap = BitmapFactory.decodeStream(input, null, decode);
        }
        if (bitmap == null || (long) bitmap.getWidth() * bitmap.getHeight() > MAX_PIXELS) {
            if (bitmap != null) bitmap.recycle();
            throw new IOException("Could not decode clean plate within the 8 megapixel limit");
        }
        if (bitmap.getWidth() != expectedWidth || bitmap.getHeight() != expectedHeight) {
            Bitmap aligned = Bitmap.createScaledBitmap(bitmap, expectedWidth, expectedHeight, true);
            if (aligned != bitmap) bitmap.recycle();
            bitmap = aligned;
        }
        File directory = new File(context.getFilesDir(), "depth-masks");
        if (!directory.isDirectory() && !directory.mkdirs()) {
            bitmap.recycle();
            throw new IOException("Could not store clean plate");
        }
        File temporary = File.createTempFile("clean-plate-", ".tmp", directory);
        try {
            try (FileOutputStream output = new FileOutputStream(temporary)) {
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
                    throw new IOException("Could not encode clean plate");
            }
            if (temporary.length() == 0 || temporary.length() > MAX_BYTES)
                throw new IOException("Clean plate PNG exceeds 16 MB");
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (InputStream input = new java.io.FileInputStream(temporary)) {
                byte[] buffer = new byte[16384]; int count;
                while ((count = input.read(buffer)) != -1) digest.update(buffer, 0, count);
            }
            String reference = DepthStorage.hex(digest.digest());
            File destination = new File(directory, reference);
            if (!destination.isFile() && !temporary.renameTo(destination))
                throw new IOException("Could not publish clean plate");
            Bundle result = new Bundle();
            result.putString("cleanPlateRef", reference);
            return result;
        } finally {
            bitmap.recycle();
            temporary.delete();
        }
    }

    private static boolean validDimensions(int width, int height) {
        return width > 0 && height > 0 && width <= 32768 && height <= 32768
                && (long) width * height <= MAX_PIXELS;
    }
}
