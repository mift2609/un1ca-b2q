// Copyright (c) 2026 Rezoss
// SPDX-License-Identifier: GPL-3.0-or-later
package io.mesalabs.depthwall;

import android.graphics.Bitmap;
import android.opengl.GLES30;
import android.opengl.GLUtils;
import android.util.Log;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.ShortBuffer;

/**
 * Depth-displaced grid mesh ("rubber sheet" 2.5D parallax). Each vertex samples the depth map
 * and shifts against tilt in proportion to its distance from the focus plane; the depth buffer
 * resolves folds so nearer surfaces win. Must be used on a thread with a current GLES 3 context.
 */
final class DepthMeshRenderer {
    private static final String TAG = "DepthWall";
    private static final int GRID = 200; // (GRID+1)^2 vertices, fits 16-bit indices
    private static final float MAX_SHIFT = 0.09f; // NDC units at strength 1, |tilt| 1

    private static final String VS = "#version 300 es\n"
            + "layout(location=0) in vec2 aGrid;\n"
            + "uniform sampler2D uDepth;\n"
            + "uniform vec4 uCrop;\n"      // uv offset.xy, uv scale.zw
            + "uniform vec2 uTilt;\n"
            + "uniform float uAmount, uFocus, uOverscan;\n"
            + "out vec2 vUv;\n"
            + "void main() {\n"
            + "  vec2 uv = uCrop.xy + aGrid * uCrop.zw;\n"
            + "  float d = texture(uDepth, uv).r;\n"
            + "  vec2 p = (aGrid * 2.0 - 1.0) * uOverscan;\n"
            + "  p.y = -p.y;\n"
            + "  p -= uTilt * (d - uFocus) * uAmount;\n"
            + "  vUv = uv;\n"
            + "  gl_Position = vec4(p, 0.5 - 0.45 * d, 1.0);\n"
            + "}\n";
    private static final String FS = "#version 300 es\n"
            + "precision mediump float;\n"
            + "uniform sampler2D uPhoto;\n"
            + "in vec2 vUv;\n"
            + "out vec4 o;\n"
            + "void main() { o = vec4(texture(uPhoto, vUv).rgb, 1.0); }\n";

    private int program, vbo, ibo, vao, photoTex, depthTex, indexCount;
    private int uDepth, uPhoto, uCrop, uTilt, uAmount, uFocus, uOverscan;
    private int viewW = 1, viewH = 1, photoW, photoH;
    private float focus = 0.5f, strength = 0.5f;
    private boolean hasContent;

    void init() {
        program = link(compile(GLES30.GL_VERTEX_SHADER, VS), compile(GLES30.GL_FRAGMENT_SHADER, FS));
        uDepth = GLES30.glGetUniformLocation(program, "uDepth");
        uPhoto = GLES30.glGetUniformLocation(program, "uPhoto");
        uCrop = GLES30.glGetUniformLocation(program, "uCrop");
        uTilt = GLES30.glGetUniformLocation(program, "uTilt");
        uAmount = GLES30.glGetUniformLocation(program, "uAmount");
        uFocus = GLES30.glGetUniformLocation(program, "uFocus");
        uOverscan = GLES30.glGetUniformLocation(program, "uOverscan");

        int n = GRID + 1;
        FloatBuffer verts = ByteBuffer.allocateDirect(n * n * 8).order(ByteOrder.nativeOrder()).asFloatBuffer();
        for (int y = 0; y < n; y++) for (int x = 0; x < n; x++) verts.put(x / (float) GRID).put(y / (float) GRID);
        verts.position(0);
        indexCount = GRID * GRID * 6;
        ShortBuffer idx = ByteBuffer.allocateDirect(indexCount * 2).order(ByteOrder.nativeOrder()).asShortBuffer();
        for (int y = 0; y < GRID; y++)
            for (int x = 0; x < GRID; x++) {
                short a = (short) (y * n + x), b = (short) (a + 1), c = (short) (a + n), d = (short) (c + 1);
                idx.put(a).put(c).put(b).put(b).put(c).put(d);
            }
        idx.position(0);
        int[] ids = new int[2];
        GLES30.glGenBuffers(2, ids, 0);
        vbo = ids[0]; ibo = ids[1];
        int[] va = new int[1];
        GLES30.glGenVertexArrays(1, va, 0);
        vao = va[0];
        GLES30.glBindVertexArray(vao);
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo);
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, n * n * 8, verts, GLES30.GL_STATIC_DRAW);
        GLES30.glEnableVertexAttribArray(0);
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 8, 0);
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, ibo);
        GLES30.glBufferData(GLES30.GL_ELEMENT_ARRAY_BUFFER, indexCount * 2, idx, GLES30.GL_STATIC_DRAW);
        GLES30.glBindVertexArray(0);

        int[] tex = new int[2];
        GLES30.glGenTextures(2, tex, 0);
        photoTex = tex[0]; depthTex = tex[1];
        hasContent = false;
    }

    void setContent(Bitmap photo, float[] depth, int dw, int dh, float focus) {
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, photoTex);
        GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, photo, 0);
        GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR_MIPMAP_LINEAR);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR);
        clampEdges();
        FloatBuffer fb = ByteBuffer.allocateDirect(depth.length * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
        fb.put(depth).position(0);
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, depthTex);
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 4);
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_R32F, dw, dh, 0, GLES30.GL_RED, GLES30.GL_FLOAT, fb);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_NEAREST);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_NEAREST);
        clampEdges();
        photoW = photo.getWidth(); photoH = photo.getHeight();
        this.focus = focus;
        hasContent = true;
        int err = GLES30.glGetError();
        if (err != 0) Log.w(TAG, "setContent glError " + err);
    }

    boolean hasContent() { return hasContent; }

    void setStrength(float s) { strength = Math.max(0f, Math.min(1f, s)); }

    void setViewport(int w, int h) { viewW = Math.max(1, w); viewH = Math.max(1, h); }

    /** tiltX/tiltY in [-1, 1]. */
    void draw(float tiltX, float tiltY) {
        GLES30.glViewport(0, 0, viewW, viewH);
        GLES30.glClearColor(0f, 0f, 0f, 1f);
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT | GLES30.GL_DEPTH_BUFFER_BIT);
        if (!hasContent) return;
        float amount = MAX_SHIFT * strength;
        // Cover-fit crop of the photo to the view aspect.
        float ia = photoW / (float) photoH, va = viewW / (float) viewH;
        float sx = 1f, sy = 1f;
        if (ia > va) sx = va / ia; else sy = ia / va;
        // Enlarge the sheet so the farthest/nearest shift never exposes an edge.
        float overscan = 1f + amount * Math.max(focus, 1f - focus) * 1.42f + 0.004f;
        GLES30.glEnable(GLES30.GL_DEPTH_TEST);
        GLES30.glDepthFunc(GLES30.GL_LEQUAL);
        GLES30.glUseProgram(program);
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0);
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, photoTex);
        GLES30.glUniform1i(uPhoto, 0);
        GLES30.glActiveTexture(GLES30.GL_TEXTURE1);
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, depthTex);
        GLES30.glUniform1i(uDepth, 1);
        GLES30.glUniform4f(uCrop, (1f - sx) / 2f, (1f - sy) / 2f, sx, sy);
        GLES30.glUniform2f(uTilt, tiltX, tiltY);
        GLES30.glUniform1f(uAmount, amount);
        GLES30.glUniform1f(uFocus, focus);
        GLES30.glUniform1f(uOverscan, overscan);
        GLES30.glBindVertexArray(vao);
        GLES30.glDrawElements(GLES30.GL_TRIANGLES, indexCount, GLES30.GL_UNSIGNED_SHORT, 0);
        GLES30.glBindVertexArray(0);
    }

    private static void clampEdges() {
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE);
    }

    private static int compile(int type, String src) {
        int s = GLES30.glCreateShader(type);
        GLES30.glShaderSource(s, src);
        GLES30.glCompileShader(s);
        int[] ok = new int[1];
        GLES30.glGetShaderiv(s, GLES30.GL_COMPILE_STATUS, ok, 0);
        if (ok[0] == 0) throw new IllegalStateException("shader: " + GLES30.glGetShaderInfoLog(s));
        return s;
    }

    private static int link(int vs, int fs) {
        int p = GLES30.glCreateProgram();
        GLES30.glAttachShader(p, vs);
        GLES30.glAttachShader(p, fs);
        GLES30.glLinkProgram(p);
        int[] ok = new int[1];
        GLES30.glGetProgramiv(p, GLES30.GL_LINK_STATUS, ok, 0);
        if (ok[0] == 0) throw new IllegalStateException("link: " + GLES30.glGetProgramInfoLog(p));
        GLES30.glDeleteShader(vs);
        GLES30.glDeleteShader(fs);
        return p;
    }
}
