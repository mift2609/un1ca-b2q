package io.mesalabs.rezoss.ai;

import android.util.Log;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Temporary diagnostic only: no raw messages, prompts, replies or titles in logs. */
public final class ReplyContextTrace {
    private static final String TAG = "RezossReplyContext";
    private static final String SALT = UUID.randomUUID().toString();
    private ReplyContextTrace() {}

    private static String canonical(String text) {
        return text == null ? "" : text.trim().replaceAll("\\s+", " ");
    }

    static String digest(String text) throws Exception {
        byte[] hash = MessageDigest.getInstance("SHA-256").digest(
                (SALT + canonical(text)).getBytes(StandardCharsets.UTF_8));
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < 12; i++) out.append(String.format("%02x", hash[i] & 255));
        return out.toString();
    }

    private static Object call(Object object, String name) throws Exception {
        return object.getClass().getMethod(name).invoke(object);
    }

    private static Object field(Object object, String name) throws Exception {
        Field f = object.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.get(object);
    }

    private static String latest(Object conversation) throws Exception {
        List<?> messages = (List<?>) call(conversation, "getMessages");
        if (messages.isEmpty()) return "";
        return String.valueOf(call(messages.get(messages.size() - 1), "getMessage"));
    }

    private static String snapshot(Object conversation) throws Exception {
        List<?> messages = (List<?>) call(conversation, "getMessages");
        StringBuilder out = new StringBuilder(" messages=" + messages.size());
        for (int i = Math.max(0, messages.size() - 7); i < messages.size(); i++) {
            Object message = messages.get(i);
            String text = String.valueOf(call(message, "getMessage"));
            String role = String.valueOf(call(message, "getPerson"));
            out.append(" m").append(i).append("=")
                    .append("OTHERS".equals(role) ? "incoming" : "USER".equals(role) ? "self" : "unknown")
                    .append(":").append(text.length()).append(":").append(digest(text));
        }
        return out.toString();
    }

    public static void capture(Object conversation) {
        stage("capture", conversation);
    }

    public static void filtered(Object conversation) {
        stage("reply_conversation", conversation);
    }

    private static void stage(String stage, Object conversation) {
        try { Log.i(TAG, "stage=" + stage + snapshot(conversation)); }
        catch (Exception failure) { unavailable(stage); }
    }

    static String[] lastTurn(String raw) {
        String dialogue = raw;
        int first = raw.indexOf("<dialogue>"), last = raw.lastIndexOf("</dialogue>");
        if (first >= 0 && last > first) dialogue = raw.substring(first + 10, last);
        dialogue = dialogue.replace("<COL>", ":");
        Matcher matcher = Pattern.compile("(?m)^[ \\t]*(Others|Friend|User|Me|<상대>|<self>)[ \\t]*:[ \\t]*").matcher(dialogue);
        String role = "unknown";
        int body = -1;
        while (matcher.find()) { role = matcher.group(1); body = matcher.end(); }
        if (body < 0) return new String[]{role, ""};
        return new String[]{role, dialogue.substring(body).trim()};
    }

    public static void prompt(String raw, String language, Object callback) {
        try {
            Object conversation = field(callback, "$conversationReplaced");
            Object id = field(callback, "$id");
            String[] turn = lastTurn(raw);
            String expected = latest(conversation);
            Log.i(TAG, "stage=reply_input id=" + id + " chars=" + raw.length()
                    + " prompt=" + digest(raw) + " lastRole=" + turn[0]
                    + " last=" + digest(turn[1]) + " expected=" + digest(expected)
                    + " lastMatches=" + canonical(turn[1]).equals(canonical(expected))
                    + snapshot(conversation));
        } catch (Exception failure) { unavailable("reply_input"); }
    }

    public static void result(Object callback, Object output) {
        try {
            Object id = field(callback, "$id");
            String raw = output.toString();
            String[] lines = raw.split("\\r?\\n");
            StringBuilder summary = new StringBuilder();
            int count = 0;
            for (String line : lines) if (!line.trim().isEmpty()) {
                summary.append(" r").append(count++).append("=").append(line.length())
                        .append(":").append(digest(line));
            }
            Log.i(TAG, "stage=generated id=" + id + " chars=" + raw.length()
                    + " count=" + count + " output=" + digest(raw) + summary);
        } catch (Exception failure) { unavailable("generated"); }
    }

    private static void unavailable(String stage) {
        Log.i(TAG, "stage=" + stage + " unavailable");
    }
}
