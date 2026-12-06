// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 ssch71
package io.mesalabs.rezoss.nudge;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.os.IBinder;
import android.os.Parcel;
import android.os.SystemClock;
import android.util.Log;
import java.io.IOException;
import org.json.JSONObject;

/**
 * Local generation through the built-in Samsung Language Core
 * (com.samsung.android.offline.languagemodel, ss_llm_1b on Hexagon V73).
 * Uses IOndevicePack.inference(String json) -> String json.
 */
final class LanguageCoreClient {
    static final String PACKAGE = "com.samsung.android.offline.languagemodel";
    private static final String SERVICE = PACKAGE + ".OndevicePackService";
    private static final String DESCRIPTOR = PACKAGE + ".sdk.IOndevicePack";
    private static final int TRANSACTION_INFERENCE = 1;
    private static final String TAG = "RezossLanguageCore";
    /** The stock prefill graph takes 384 tokens; keep the prompt well inside it. */
    static final int MAX_INPUT_CHARS = 700;

    private final Context context;
    private final Object lock = new Object();
    private IBinder binder;
    private boolean bound;
    private final ServiceConnection connection = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name, IBinder service) {
            synchronized (lock) { binder = service; lock.notifyAll(); }
        }
        @Override public void onServiceDisconnected(ComponentName name) {
            synchronized (lock) { binder = null; }
        }
        @Override public void onBindingDied(ComponentName name) {
            synchronized (lock) { binder = null; if (bound) { try { context.unbindService(this); } catch (Exception ignored) {} bound = false; } }
        }
    };

    LanguageCoreClient(Context context) { this.context = context.getApplicationContext(); }

    static boolean installed(Context context) {
        try { context.getPackageManager().getPackageInfo(PACKAGE, 0); return true; }
        catch (PackageManager.NameNotFoundException e) { return false; }
    }

    boolean ensureBound(long deadline) {
        synchronized (lock) {
            if (binder != null && binder.isBinderAlive()) return true;
            if (!bound) {
                Intent intent = new Intent().setComponent(new ComponentName(PACKAGE, SERVICE));
                bound = context.bindService(intent, connection, Context.BIND_AUTO_CREATE);
                if (!bound) { Log.e(TAG, "bindService failed"); return false; }
            }
            long wait;
            while ((binder == null || !binder.isBinderAlive()) && (wait = deadline - SystemClock.elapsedRealtime()) > 0) {
                try { lock.wait(wait); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return false; }
            }
            return binder != null && binder.isBinderAlive();
        }
    }

    void close() {
        synchronized (lock) {
            if (bound) { try { context.unbindService(connection); } catch (Exception ignored) {} }
            bound = false; binder = null;
        }
    }

    /** Runs one generation; returns the model text or throws. */
    String generate(String prompt, long deadline) throws Exception {
        if (!ensureBound(deadline)) throw new IOException("language_core_unavailable");
        IBinder b;
        synchronized (lock) { b = binder; }
        JSONObject request = new JSONObject()
                .put("requestedApp", context.getPackageName())
                .put("type", "generic")
                .put("lang", language(prompt))
                .put("content", toLanguageCorePrompt(prompt));
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESCRIPTOR);
            data.writeString(request.toString());
            if (!b.transact(TRANSACTION_INFERENCE, data, reply, 0)) throw new IOException("language_core_transact");
            reply.readException();
            String raw = reply.readString();
            if (raw == null || raw.isEmpty()) throw new IOException("language_core_empty");
            JSONObject response = new JSONObject(raw);
            if (!response.optBoolean("isSuccess", false)) {
                throw new IOException("language_core_failed:" + response.optInt("resultCode", -1) + ":" + response.optString("errorMsg"));
            }
            String text = response.optString("response", "").trim();
            if (text.isEmpty()) throw new IOException("language_core_empty");
            return text;
        } finally { data.recycle(); reply.recycle(); }
    }

    static String language(String text) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c >= 0xAC00 && c <= 0xD7A3) return "ko";
        }
        return "en";
    }

    /**
     * The AIOS prompts are written for an instruction model; ss_llm_1b only
     * knows the "[{<(Task)>}] ... [{<(Input)>}] ... [{<(Tag)>}]" layout.
     */
    static String toLanguageCorePrompt(String prompt) {
        String p = prompt.replace("/no_think", "").trim();
        String task = p, input = "";
        int m = p.indexOf("<messages>");
        if (m >= 0) {
            task = p.substring(0, m).trim();
            int e = p.indexOf("</messages>", m);
            input = p.substring(m + "<messages>".length(), e < 0 ? p.length() : e).trim();
        } else {
            int split = p.indexOf("\n\n");
            if (split > 0) { task = p.substring(0, split).trim(); input = p.substring(split).trim(); }
        }
        if (input.length() > MAX_INPUT_CHARS) input = input.substring(input.length() - MAX_INPUT_CHARS);
        if (task.length() > 300) task = task.substring(0, 300);
        String lower = p.toLowerCase(java.util.Locale.ROOT);
        String tag = lower.contains("summar") || p.contains("요약") ? "Summary" : "Reply";
        return "[{<(Task)>}]\n" + task + "\n\n[{<(Input)>}]\n" + (input.isEmpty() ? task : input) + "\n\n[{<(" + tag + ")>}]\n";
    }
}
