// Copyright (c) 2026 Rezoss
// SPDX-License-Identifier: GPL-3.0-or-later
package io.mesalabs.liveeffectlab;

import android.app.Service;
import android.content.ComponentName;
import android.content.ServiceConnection;
import android.content.Intent;
import android.content.Context;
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
        File output = null;
        try {
            boolean sample = request.getBoolean("alignmentSample");
            image = decode(new File(getFilesDir(), sample ? "alignment-photo.png" : "photo.png"));
            if (request.getBoolean("mask")) mask = decode(new File(getFilesDir(), sample ? "alignment-subject.png" : "subject.png"));
            float focal = request.getFloat("focal", 35f);
            if (!Float.isFinite(focal) || focal <= 0 || focal > 500) throw new IOException("Invalid focal length");
            ByteBuffer scene = callSpatialCore(image, mask, focal);
            output = new File(getFilesDir(), "generated-" + request.getLong("requestId") + ".scene");
            DonorRuntime.save(output, scene);
            reply(reply, "Samsung Spatial Core returned " + output.length() + " scene bytes; provider transaction 2. "
                    + "This proves provider generation only; renderer playback is a separate result.", true, output.getName());
        } catch (Throwable failure) {
            reply(reply, "Spatial Core provider call failed: " + DonorRuntime.error(failure), false, null);
        } finally {
            if (image != null) image.recycle();
            if (mask != null) mask.recycle();
            new Handler(Looper.getMainLooper()).post(() -> busy = false);
        }
    }

    private ByteBuffer callSpatialCore(Bitmap image, Bitmap mask, float focal) throws Exception {
        final String descriptor = "com.samsung.android.spatialaiprovider.ISpatialAiService";
        final ComponentName component = new ComponentName("com.samsung.android.spatialaiprovider",
                "com.samsung.android.spatialaiprovider.SpatialAiService");
        final CountDownLatch connected = new CountDownLatch(1);
        final IBinder[] binder = new IBinder[1];
        final Throwable[] bindFailure = new Throwable[1];
        ServiceConnection connection = new ServiceConnection() {
            @Override public void onServiceConnected(ComponentName name, IBinder service) { binder[0] = service; connected.countDown(); }
            @Override public void onServiceDisconnected(ComponentName name) { binder[0] = null; }
            @Override public void onBindingDied(ComponentName name) { bindFailure[0] = new IOException("Spatial Core binding died"); connected.countDown(); }
            @Override public void onNullBinding(ComponentName name) { bindFailure[0] = new IOException("Spatial Core returned a null Binder"); connected.countDown(); }
        };
        boolean bound = false;
        try {
            bound = bindService(new Intent().setComponent(component), connection, Context.BIND_AUTO_CREATE);
            if (!bound) throw new IOException("SpatialAiService bindService returned false");
            if (!connected.await(20, TimeUnit.SECONDS)) throw new IOException("Timed out waiting for SpatialAiService Binder");
            if (bindFailure[0] != null) throw new IOException("SpatialAiService unavailable", bindFailure[0]);
            IBinder remote = binder[0];
            if (remote == null || !remote.isBinderAlive()) throw new IOException("SpatialAiService Binder is dead");
            Parcel data = Parcel.obtain(), response = Parcel.obtain();
            try {
                data.writeInterfaceToken(descriptor);
                data.writeTypedObject(image, 0);
                data.writeTypedObject(mask, 0);
                data.writeFloat(focal);
                if (!remote.transact(2, data, response, 0)) throw new IOException("SpatialAiService does not implement scene transaction 2");
                response.readException();
                SharedMemory shared = response.readInt() == 0 ? null : SharedMemory.CREATOR.createFromParcel(response);
                if (shared == null) throw new IOException("SpatialAiService returned no scene");
                try {
                    int size = shared.getSize();
                    if (size < 16 || size > 128 * 1024 * 1024) throw new IOException("Provider scene size outside lab limit: " + size);
                    ByteBuffer mapped = shared.mapReadOnly();
                    try {
                        ByteBuffer scene = ByteBuffer.allocateDirect(size).order(ByteOrder.nativeOrder());
                        scene.put(mapped); scene.flip();
                        return scene;
                    } finally { SharedMemory.unmap(mapped); }
                } finally { shared.close(); }
            } finally { data.recycle(); response.recycle(); }
        } catch (SecurityException denied) {
            throw new IOException("SpatialAiService binding or transaction denied; check provider signature permission", denied);
        } finally {
            if (bound) unbindService(connection);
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
