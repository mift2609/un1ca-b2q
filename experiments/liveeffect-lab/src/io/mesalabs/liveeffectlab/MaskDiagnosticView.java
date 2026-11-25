// Copyright (c) 2026 Rezoss
// SPDX-License-Identifier: GPL-3.0-or-later
package io.mesalabs.liveeffectlab;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

/** Shows the alpha silhouette at the exact image transform used by the adjacent cutout. */
final class MaskDiagnosticView extends View {
    private final Paint maskPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private Bitmap mask;
    private ExperimentalLiveEffectPreview source;

    MaskDiagnosticView(Context context) { this(context, null); }
    MaskDiagnosticView(Context context, AttributeSet attrs) {
        super(context, attrs);
        labelPaint.setColor(Color.WHITE);
        labelPaint.setTextAlign(Paint.Align.CENTER);
        labelPaint.setShadowLayer(4f, 0f, 1f, Color.BLACK);
        setBackgroundColor(0xff080d14);
    }

    void setSource(ExperimentalLiveEffectPreview preview) { source = preview; }

    synchronized void loadMask(Bitmap value) {
        if (mask != null) mask.recycle();
        mask = value;
        invalidate();
    }

    synchronized void clearMask() {
        if (mask != null) mask.recycle();
        mask = null;
        invalidate();
    }

    @Override protected synchronized void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        canvas.drawColor(0xff080d14);
        ExperimentalLiveEffectPreview.FrameGeometry frame = source == null ? null : source.currentFrame();
        if (mask == null || mask.isRecycled() || frame == null) {
            labelPaint.setTextSize(14f * getResources().getDisplayMetrics().density);
            canvas.drawText("MASK FRAME UNAVAILABLE", getWidth() * .5f, getHeight() * .5f, labelPaint);
            return;
        }
        canvas.drawBitmap(mask, null, frame.front, maskPaint);
        float density = getResources().getDisplayMetrics().density;
        labelPaint.setTextSize(12f * density);
        canvas.drawText("MATCHED MASK · FRAME " + frame.sequence,
                getWidth() * .5f, 22f * density, labelPaint);
        labelPaint.setTextSize(10f * density);
        canvas.drawText(String.format(java.util.Locale.US, "tilt %.2f, %.2f", frame.tiltX, frame.tiltY),
                getWidth() * .5f, getHeight() - 14f * density, labelPaint);
        postInvalidateDelayed(500);
    }
}
