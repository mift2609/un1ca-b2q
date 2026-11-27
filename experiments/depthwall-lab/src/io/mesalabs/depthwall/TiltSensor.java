// Copyright (c) 2026 Rezoss
// SPDX-License-Identifier: GPL-3.0-or-later
package io.mesalabs.depthwall;

import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;

/**
 * Relative device tilt in [-1, 1] from the game rotation vector (no magnetometer jitter).
 * A slowly following baseline makes any holding angle the neutral pose.
 */
final class TiltSensor implements SensorEventListener {
    private static final float RANGE_RAD = 0.30f;   // ~17 degrees for full effect
    private static final float BASELINE_FOLLOW = 0.015f;

    private final SensorManager sm;
    private final Sensor sensor;
    private final float[] rot = new float[9], ori = new float[3];
    private float basePitch, baseRoll;
    private boolean hasBase;
    private volatile float x, y;

    TiltSensor(Context c) {
        sm = (SensorManager) c.getSystemService(Context.SENSOR_SERVICE);
        Sensor s = sm == null ? null : sm.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR);
        if (s == null && sm != null) s = sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR);
        sensor = s;
    }

    boolean available() { return sensor != null; }

    void start() {
        hasBase = false;
        if (sensor != null) sm.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME);
    }

    void stop() {
        if (sensor != null) sm.unregisterListener(this);
        x = y = 0f;
    }

    float x() { return x; }
    float y() { return y; }

    @Override public void onSensorChanged(SensorEvent e) {
        SensorManager.getRotationMatrixFromVector(rot, e.values);
        SensorManager.getOrientation(rot, ori);
        float pitch = ori[1], roll = ori[2];
        if (!hasBase) { basePitch = pitch; baseRoll = roll; hasBase = true; }
        basePitch += (pitch - basePitch) * BASELINE_FOLLOW;
        baseRoll += (roll - baseRoll) * BASELINE_FOLLOW;
        x = clamp((roll - baseRoll) / RANGE_RAD);
        y = clamp((pitch - basePitch) / RANGE_RAD);
    }

    @Override public void onAccuracyChanged(Sensor s, int a) {}

    private static float clamp(float v) { return v < -1f ? -1f : (v > 1f ? 1f : v); }
}
