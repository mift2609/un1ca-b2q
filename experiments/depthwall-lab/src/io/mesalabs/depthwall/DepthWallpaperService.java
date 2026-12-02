// Copyright (c) 2026 Rezoss
// SPDX-License-Identifier: GPL-3.0-or-later
package io.mesalabs.depthwall;

import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLExt;
import android.opengl.EGLSurface;
import android.os.Handler;
import android.os.HandlerThread;
import android.service.wallpaper.WallpaperService;
import android.util.Log;
import android.view.Choreographer;
import android.view.SurfaceHolder;

/** Live wallpaper: renders the saved photo + depth with tilt parallax. No ML in this process. */
public final class DepthWallpaperService extends WallpaperService {
    private static final String TAG = "DepthWall";

    @Override public Engine onCreateEngine() { return new GlEngine(); }

    private final class GlEngine extends Engine implements Choreographer.FrameCallback {
        private final HandlerThread thread = new HandlerThread("DepthWallGL");
        private final Handler gl;
        private final TiltSensor tilt = new TiltSensor(DepthWallpaperService.this);
        private final DepthMeshRenderer renderer = new DepthMeshRenderer();
        private EGLDisplay dpy = EGL14.EGL_NO_DISPLAY;
        private EGLContext ctx = EGL14.EGL_NO_CONTEXT;
        private EGLSurface surf = EGL14.EGL_NO_SURFACE;
        private EGLConfig config;
        private boolean visible, frameQueued, rendererReady;
        private long generation = -1;
        private float sx, sy;          // smoothed tilt actually drawn
        private int stillFrames;

        GlEngine() {
            thread.start();
            gl = new Handler(thread.getLooper());
        }

        @Override public void onCreate(SurfaceHolder holder) {
            super.onCreate(holder);
            setOffsetNotificationsEnabled(false);
        }

        @Override public void onSurfaceCreated(SurfaceHolder holder) {
            gl.post(() -> createSurface(holder));
        }

        @Override public void onSurfaceChanged(SurfaceHolder holder, int format, int w, int h) {
            gl.post(() -> { renderer.setViewport(w, h); stillFrames = 0; requestFrame(); });
        }

        @Override public void onSurfaceDestroyed(SurfaceHolder holder) {
            // Must finish before returning: the Surface is invalid afterwards.
            final Object lock = new Object();
            final boolean[] done = {false};
            gl.post(() -> {
                destroySurface();
                synchronized (lock) { done[0] = true; lock.notifyAll(); }
            });
            synchronized (lock) {
                long until = System.currentTimeMillis() + 2000;
                while (!done[0] && System.currentTimeMillis() < until) {
                    try { lock.wait(100); } catch (InterruptedException e) { break; }
                }
            }
        }

        @Override public void onVisibilityChanged(boolean v) {
            gl.post(() -> {
                visible = v;
                if (v) { tilt.start(); reloadIfChanged(); stillFrames = 0; requestFrame(); }
                else tilt.stop();
            });
        }

        @Override public void onDestroy() {
            gl.post(() -> {
                tilt.stop();
                destroySurface();
                if (ctx != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(dpy, ctx);
                if (dpy != EGL14.EGL_NO_DISPLAY) EGL14.eglTerminate(dpy);
                ctx = EGL14.EGL_NO_CONTEXT; dpy = EGL14.EGL_NO_DISPLAY;
                thread.quitSafely();
            });
            super.onDestroy();
        }

        // ---------------- GL thread ----------------
        private void createSurface(SurfaceHolder holder) {
            if (dpy == EGL14.EGL_NO_DISPLAY) {
                dpy = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
                int[] ver = new int[2];
                EGL14.eglInitialize(dpy, ver, 0, ver, 1);
                int[] attrs = {EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR,
                        EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8,
                        EGL14.EGL_DEPTH_SIZE, 16, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT, EGL14.EGL_NONE};
                EGLConfig[] cfgs = new EGLConfig[1];
                int[] num = new int[1];
                EGL14.eglChooseConfig(dpy, attrs, 0, cfgs, 0, 1, num, 0);
                config = cfgs[0];
                ctx = EGL14.eglCreateContext(dpy, config, EGL14.EGL_NO_CONTEXT,
                        new int[]{EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE}, 0);
            }
            surf = EGL14.eglCreateWindowSurface(dpy, config, holder.getSurface(), new int[]{EGL14.EGL_NONE}, 0);
            if (surf == EGL14.EGL_NO_SURFACE || !EGL14.eglMakeCurrent(dpy, surf, surf, ctx)) {
                Log.e(TAG, "EGL surface failed: 0x" + Integer.toHexString(EGL14.eglGetError()));
                return;
            }
            if (!rendererReady) { renderer.init(); rendererReady = true; generation = -1; }
            android.graphics.Rect r = holder.getSurfaceFrame();
            renderer.setViewport(r.width(), r.height());
            reloadIfChanged();
            stillFrames = 0;
            requestFrame();
        }

        private void destroySurface() {
            if (surf != EGL14.EGL_NO_SURFACE) {
                EGL14.eglMakeCurrent(dpy, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
                EGL14.eglDestroySurface(dpy, surf);
                surf = EGL14.EGL_NO_SURFACE;
            }
        }

        private void reloadIfChanged() {
            if (!rendererReady || surf == EGL14.EGL_NO_SURFACE) return;
            DepthStore.Settings s = DepthStore.settings(DepthWallpaperService.this);
            renderer.setStrength(s.strength);
            if (s.generation == generation && renderer.hasContent()) return;
            DepthStore.Content c = DepthStore.load(DepthWallpaperService.this);
            generation = s.generation;
            if (c == null) { Log.w(TAG, "no saved depth content yet"); return; }
            renderer.setContent(c.photo, c.depth, c.depthW, c.depthH, c.focus);
            c.photo.recycle();
            Log.i(TAG, "loaded content generation " + generation);
        }

        private void requestFrame() {
            if (frameQueued || !visible || surf == EGL14.EGL_NO_SURFACE) return;
            frameQueued = true;
            Choreographer.getInstance().postFrameCallback(this);
        }

        @Override public void doFrame(long frameTimeNanos) {
            frameQueued = false;
            if (!visible || surf == EGL14.EGL_NO_SURFACE) return;
            float tx = tilt.x(), ty = tilt.y();
            float nx = sx + (tx - sx) * 0.18f, ny = sy + (ty - sy) * 0.18f;
            boolean moving = Math.abs(nx - sx) > 0.0008f || Math.abs(ny - sy) > 0.0008f;
            sx = nx; sy = ny;
            stillFrames = moving ? 0 : stillFrames + 1;
            if (stillFrames < 3) {
                renderer.draw(sx, sy);
                EGL14.eglSwapBuffers(dpy, surf);
            }
            // Keep polling at vsync while visible, but only redraw when the tilt changes.
            if (stillFrames < 90) requestFrame();
            else gl.postDelayed(() -> { stillFrames = 60; requestFrame(); }, 100);
        }
    }
}
