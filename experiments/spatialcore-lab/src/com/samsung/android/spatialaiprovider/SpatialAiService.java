// Copyright (c) 2026 Rezoss
// SPDX-License-Identifier: GPL-3.0-or-later
package com.samsung.android.spatialaiprovider;

import android.app.Service;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Parcel;
import android.os.SharedMemory;
import android.system.OsConstants;
import android.util.Log;

import io.mesalabs.depthwall.SpatialScene;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Wire-compatible ISpatialAiService (descriptor + transaction codes from Photo Editor's client),
 * backed by Depth Anything V2 instead of ArcSoft. Lives in package io.mesalabs.spatialcore; the
 * class name matches Samsung's so the client's setClassName() only needs a package change.
 */
public final class SpatialAiService extends Service {
    private static final String TAG = "SpatialCoreLab";
    private static final String DESCRIPTOR = "com.samsung.android.spatialaiprovider.ISpatialAiService";
    private static final String PHOTO_EDITOR = "com.sec.android.mimage.photoretouching";
    private static final int VERSION = 950601300;

    private final Binder binder = new Binder() {
        @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws android.os.RemoteException {
            if (code == INTERFACE_TRANSACTION) { reply.writeString(DESCRIPTOR); return true; }
            if (code < 1 || code > 5) return super.onTransact(code, data, reply, flags);
            data.enforceInterface(DESCRIPTOR);
            authorize();
            switch (code) {
                case 1:
                    reply.writeNoException();
                    reply.writeInt(VERSION);
                    return true;
                case 2: {
                    Bitmap img = readBitmap(data), mask = readBitmap(data);
                    float focal = data.readFloat();
                    SpatialScene.Result r = generate(img, mask, focal);
                    reply.writeNoException();
                    writeTyped(reply, r == null ? null : shared("3d_model", r.scene));
                    return true;
                }
                case 3: {
                    Bitmap img = readBitmap(data), mask = readBitmap(data);
                    float focal = data.readFloat();
                    SpatialScene.Result r = generate(img, mask, focal);
                    Bundle out = null;
                    if (r != null) {
                        out = new Bundle();
                        out.putParcelable("key_3d_model", shared("3d_model", r.scene));
                        ByteBuffer depth = ByteBuffer.allocate(r.depth.length * 4).order(ByteOrder.nativeOrder());
                        depth.asFloatBuffer().put(r.depth);
                        out.putParcelable("key_depth_map", shared("depth_map", depth.array()));
                    }
                    reply.writeNoException();
                    writeTyped(reply, out);
                    return true;
                }
                case 4:
                    reply.writeNoException();
                    reply.writeInt(0);
                    return true;
                case 5:
                    readBitmap(data);
                    reply.writeNoException();
                    reply.writeString(null);
                    return true;
                default:
                    return false;
            }
        }
    };

    private void authorize() {
        int uid = Binder.getCallingUid();
        if (uid == android.os.Process.myUid()) return;
        try {
            if (uid == getPackageManager().getApplicationInfo(PHOTO_EDITOR, 0).uid) return;
        } catch (PackageManager.NameNotFoundException ignored) {}
        throw new SecurityException("Photo Editor only");
    }

    private SpatialScene.Result generate(Bitmap img, Bitmap mask, float focal) {
        if (img == null) return null;
        long id = Binder.clearCallingIdentity();
        try {
            return SpatialScene.build(this, img, mask, focal);
        } catch (Throwable t) {
            Log.e(TAG, "scene generation failed", t);
            return null;
        } finally {
            Binder.restoreCallingIdentity(id);
        }
    }

    private static Bitmap readBitmap(Parcel p) {
        return p.readInt() != 0 ? Bitmap.CREATOR.createFromParcel(p) : null;
    }

    private static void writeTyped(Parcel p, android.os.Parcelable v) {
        if (v == null) { p.writeInt(0); return; }
        p.writeInt(1);
        v.writeToParcel(p, android.os.Parcelable.PARCELABLE_WRITE_RETURN_VALUE);
    }

    private static SharedMemory shared(String name, byte[] bytes) {
        try {
            SharedMemory m = SharedMemory.create(name, bytes.length);
            ByteBuffer map = m.mapReadWrite();
            map.put(bytes);
            SharedMemory.unmap(map);
            m.setProtect(OsConstants.PROT_READ);
            return m;
        } catch (Exception e) {
            throw new IllegalStateException("SharedMemory " + name + ": " + e);
        }
    }

    @Override public IBinder onBind(Intent intent) {
        Log.i(TAG, "bind from " + intent);
        return binder;
    }
}
