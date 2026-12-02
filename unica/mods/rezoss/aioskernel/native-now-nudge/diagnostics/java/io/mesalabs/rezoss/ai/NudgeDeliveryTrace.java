package io.mesalabs.rezoss.ai;

import android.content.Intent;
import android.util.Log;
import java.util.List;

/** Temporary metadata-only delivery diagnostics; not part of the ROM build. */
public final class NudgeDeliveryTrace {
    private static void event(String message) {
        try { Log.i("RezossNudgeTrace", message); } catch (Throwable ignored) { }
    }
    public static void captureInit() { event("capture init entered"); }
    public static void registerHandler() { event("register legacy handler"); }
    public static void handlerEnter() { event("handler enter chat"); }
    public static void handlerMessages() { event("handler messages"); }
    public static void handlerStart() { event("handler start reply"); }
    public static void resolverExecute() { event("resolver execute"); }
    public static void resolverExit() { event("resolver exit"); }
    public static void actionBuild() { event("build nudge actions"); }
    public static void recallAction() { event("recall action entry"); }
    public static void keyboardVisible(boolean visible) { event("keyboard visible=" + visible); }
    public static void pdi(boolean enabled) { event("pdi processing=" + enabled); }
    public static void sendAllowed(boolean allowed) { event("payload allowed=" + allowed); }
    public static void ccs(boolean reply, boolean nudge, boolean ftu) {
        event("ccs flags reply/nudge/ftu=" + reply + "/" + nudge + "/" + ftu);
    }
    public static void actions(List<?> rows) { event("parsed recall actions=" + (rows == null ? -1 : rows.size())); }
    public static void odiRows(List<?> rows) { event("odi rows=" + (rows == null ? -1 : rows.size())); }
    public static void payload(List<?> rows, String target) {
        event("payload count=" + (rows == null ? -1 : rows.size()) + " target=" + target);
    }
    public static void send(Intent intent) {
        event("broadcast action=" + intent.getAction() + " target=" + intent.getPackage());
    }
}
