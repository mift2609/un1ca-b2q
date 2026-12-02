package io.mesalabs.rezoss.ai;

import android.content.Intent;
import android.inputmethodservice.InputMethodService;
import android.os.SystemClock;
import android.util.Log;
import android.view.inputmethod.InputConnection;
import java.lang.ref.WeakReference;

/** Bounded metadata-only observation. Never blocks a hide or stores reply text. */
public final class NativeReplyDismissalTrace {
    private static WeakReference<InputMethodService> service = new WeakReference<>(null);
    private static WeakReference<Object> payload = new WeakReference<>(null);
    private static long acceptedAt;
    private static boolean completed;
    private static boolean shown;
    private static int budget;

    private NativeReplyDismissalTrace() {}

    public static void start(InputMethodService ime) {
        end("input_start");
        service = new WeakReference<>(ime);
    }

    public static void finish() {
        end("input_finish");
        service.clear();
    }

    public static void accepted(Object data) {
        if (data == null || service.get() == null || ShadeReplyKeyboard.active()) return;
        payload = new WeakReference<>(data);
        acceptedAt = SystemClock.elapsedRealtime();
        completed = true;
        shown = false;
        budget = 16;
        record("completed", "accepted");
    }

    public static void shown(Object data) {
        if (!completed || payload.get() != data) return;
        shown = true;
        record("shown", "controller_show");
    }

    /** Recognizes only native lifecycle actions; caller always passes them through. */
    public static boolean event(Intent intent) {
        String action = intent.getAction();
        if (action == null) return false;
        String prefix = "com.samsung.android.intent.action.";
        if (!action.startsWith(prefix)) return false;
        String name = action.substring(prefix.length());
        switch (name) {
            case "PREPARE_SUGGESTED_REPLIES":
            case "FAILED_SUGGESTED_REPLIES":
            case "EXIT":
            case "USER_SENT":
            case "NOW_NUDGE":
            case "SUGGESTED_REPLIES":
                end(name);
                return true;
            default:
                return false;
        }
    }

    public static void selection() {
        if (completed && emptyEditor() != 1) end("editor_changed_or_unknown");
    }

    public static void hide() {
        if (!completed) return;
        // Inspect locally, emit only an allowlisted reason: no frames or messages.
        String reason = "other";
        for (StackTraceElement frame : Thread.currentThread().getStackTrace()) {
            if (!"jk.t".equals(frame.getClassName())) continue;
            switch (frame.getMethodName()) {
                case "G": reason = "display_policy"; break;
                case "p": case "o": reason = "configuration"; break;
                case "t": case "s": reason = "input_finish"; break;
                case "A": reason = "keyboard_view"; break;
                case "H": reason = "receiver_reset"; break;
                case "J": reason = "failure"; break;
                case "K": reason = "eligibility"; break;
                case "y": reason = "unbind"; break;
                case "z": reason = "selection"; break;
                default: continue;
            }
            break;
        }
        record("hide", reason);
        // Observation only until a specific premature dismissal is confirmed.
    }

    private static int emptyEditor() {
        InputMethodService ime = service.get();
        if (ime == null) return -1;
        try {
            InputConnection connection = ime.getCurrentInputConnection();
            if (connection == null) return -1;
            CharSequence before = connection.getTextBeforeCursor(1, 0);
            CharSequence after = connection.getTextAfterCursor(1, 0);
            CharSequence selected = connection.getSelectedText(0);
            if (before == null || after == null) return -1;
            return before.length() == 0 && after.length() == 0
                    && (selected == null || selected.length() == 0) ? 1 : 0;
        } catch (RuntimeException unavailable) {
            return -1;
        }
    }

    private static void end(String reason) {
        if (completed) record("invalidate", reason);
        completed = false;
        shown = false;
        payload.clear();
    }

    private static void record(String event, String reason) {
        long age = SystemClock.elapsedRealtime() - acceptedAt;
        if (budget <= 0 || age > 60000 || age < 0) return;
        budget--;
        Log.i("RezossNudgeLife", "event=" + event + " reason=" + reason
                + " shown=" + shown + " empty=" + emptyEditor() + " age_ms=" + age);
    }
}
