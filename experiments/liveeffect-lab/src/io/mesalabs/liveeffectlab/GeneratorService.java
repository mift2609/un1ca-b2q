// Copyright (c) 2026 Rezoss
// SPDX-License-Identifier: GPL-3.0-or-later
package io.mesalabs.liveeffectlab;

import android.app.Service;
import android.content.Intent;
import android.graphics.*;
import android.os.*;
import java.io.*;
import java.nio.*;
import java.util.concurrent.*;

/** Native generation is isolated from the renderer/UI process. */
public final class GeneratorService extends Service {
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private boolean busy;
    private final Messenger messenger = new Messenger(new Handler(Looper.getMainLooper(), message -> {
        if (message.what != 1 || message.replyTo == null) return false;
        if (busy) { reply(message.replyTo, "Generator is busy", false, null); return true; }
        busy = true;
        final Messenger reply = message.replyTo;
        final Bundle request = new Bundle(message.getData());
        executor.execute(() -> generate(request, reply));
        return true;
    }));
    @Override public IBinder onBind(Intent intent) { return messenger.getBinder(); }
    private void generate(Bundle request, Messenger reply) {
        Bitmap image = null, mask = null;
        Class<?> model = null;
        File output = null;
        try {
            image = decode(new File(getFilesDir(), "photo.png"));
            if (request.getBoolean("mask")) mask = decode(new File(getFilesDir(), "subject.png"));
            float focal = request.getFloat("focal", 35f);
            if (!Float.isFinite(focal) || focal <= 0 || focal > 500) throw new IOException("Invalid focal length");
            model = DonorRuntime.type(this, "com.arcsoft.ai3dphoto.ArcSoftReality3DModel");
            ByteBuffer scene = (ByteBuffer)model.getMethod("fromBitmap", Bitmap.class, Bitmap.class,
                    float.class, int.class).invoke(null, image, mask, focal, 0);
            if (scene == null || scene.remaining() < 16) throw new IOException("Native generator returned no scene");
            output = new File(getFilesDir(), "generated-" + request.getLong("requestId") + ".scene");
            DonorRuntime.save(output, scene);
            String depthStatus;
            try {
                ByteBuffer depth = ByteBuffer.allocateDirect(1024 * 1024 * 4).order(ByteOrder.nativeOrder());
                long status = ((Number)model.getMethod("getPredictDepth", ByteBuffer.class, int.class,
                        int.class).invoke(null, depth, 1024, 1024)).longValue();
                depthStatus = "Source depth status=" + status;
                if (status == 0) {
                    DonorRuntime.save(new File(getFilesDir(), "source-depth-" + request.getLong("requestId") + ".raw"), depth);
                    depthStatus += " (raw 1024×1024×4; not a per-frame mask)";
                }
            } catch (Throwable problem) { depthStatus = "Source depth unavailable: " + DonorRuntime.error(problem); }
            reply(reply, "Generated " + output.length() + " bytes. " + depthStatus, true, output.getName());
        } catch (Throwable failure) {
            reply(reply, DonorRuntime.error(failure), false, null);
        } finally {
            if (model != null) try { model.getMethod("release").invoke(null); } catch (Throwable ignored) { }
            if (image != null) image.recycle();
            if (mask != null) mask.recycle();
            new Handler(Looper.getMainLooper()).post(() -> busy = false);
        }
    }
    private static Bitmap decode(File file) throws IOException {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true; BitmapFactory.decodeFile(file.toString(), options);
        if (options.outWidth <= 0 || options.outHeight <= 0 || options.outWidth > 2048 || options.outHeight > 2048)
            throw new IOException("Image outside lab limits");
        options.inJustDecodeBounds = false; options.inPreferredConfig = Bitmap.Config.ARGB_8888;
        Bitmap bitmap = BitmapFactory.decodeFile(file.toString(), options);
        if (bitmap == null) throw new IOException("Cannot decode image");
        Bitmap result = bitmap.copy(Bitmap.Config.ARGB_8888, false); bitmap.recycle();
        if (result == null) throw new IOException("Cannot allocate image");
        return result;
    }
    private static void reply(Messenger target, String status, boolean success, String scene) {
        Message message = Message.obtain(null, 2); Bundle data = new Bundle();
        data.putString("status", status); data.putBoolean("success", success); data.putString("scene", scene);
        message.setData(data);
        try { target.send(message); } catch (RemoteException ignored) { }
    }
    @Override public void onDestroy() { executor.shutdown(); super.onDestroy(); }
}
