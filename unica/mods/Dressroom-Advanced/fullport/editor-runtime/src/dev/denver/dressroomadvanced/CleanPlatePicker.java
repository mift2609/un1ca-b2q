package dev.denver.dressroomadvanced;

import android.content.Context;
import android.content.Intent;
import android.database.ContentObserver;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

final class CleanPlatePicker {
    interface Result { void accept(Bundle result); }
    private CleanPlatePicker() {}

    static void open(Context context, int expectedWidth, int expectedHeight, Result callback) {
        Bundle extras = new Bundle();
        extras.putInt("expectedWidth", expectedWidth);
        extras.putInt("expectedHeight", expectedHeight);
        Bundle ticket = context.getContentResolver().call(
                SettingsProvider.URI, "beginCleanPlatePick", null, extras);
        if (ticket == null) throw new IllegalStateException("Clean plate picker unavailable");
        String token = ticket.getString("token");
        Context application = context.getApplicationContext();
        Handler handler = new Handler(Looper.getMainLooper());
        var observer = new ContentObserver(handler) {
            boolean delivered;
            final Runnable expiry = () -> application.getContentResolver().unregisterContentObserver(this);
            @Override public void onChange(boolean self) {
                if (delivered) return;
                Bundle result = application.getContentResolver().call(
                        SettingsProvider.URI, "cleanPlatePickResult", token, null);
                if (result == null || !result.getBoolean("done")) return;
                delivered = true;
                handler.removeCallbacks(expiry);
                application.getContentResolver().unregisterContentObserver(this);
                callback.accept(result);
            }
            void cancel() {
                handler.removeCallbacks(expiry);
                application.getContentResolver().unregisterContentObserver(this);
            }
        };
        application.getContentResolver().registerContentObserver(
                CleanPlateFiles.resultUri(token), false, observer);
        handler.postDelayed(observer.expiry, 30 * 60_000L);
        try {
            Intent intent = new Intent()
                    .setClassName("com.samsung.android.app.dressroom",
                            "dev.denver.dressroomadvanced.CleanPlatePickerActivity")
                    .putExtra("token", token)
                    .putExtra("expectedWidth", expectedWidth)
                    .putExtra("expectedHeight", expectedHeight);
            context.startActivity(intent);
        } catch (RuntimeException error) {
            observer.cancel();
            throw error;
        }
    }
}
