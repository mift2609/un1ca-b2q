package io.mesalabs.rezoss.ai;

import android.content.Context;
import android.os.SystemClock;
import android.util.Log;
import java.lang.reflect.Method;
import java.util.*;

/** Reuses Samsung ODI and live contextual-reply support metadata. No text logging. */
public final class ConversationLanguageRecheck {
    public static String resolve(final Object odi, List<String> messages,
            String original, Context context) {
        long started = SystemClock.elapsedRealtime();
        try {
            Class<?> type = Class.forName("com.samsung.android.smartsuggestions.service.smartreply.prompt.sr.SupportedLanguageRetriever");
            Object retriever = type.getConstructor(Context.class).newInstance(context);
            String metadata = (String) type.getMethod("getMetaData").invoke(retriever);
            if (metadata == null || metadata.isEmpty()
                    || Boolean.TRUE.equals(type.getMethod("isStubMetaData", String.class).invoke(retriever, metadata))) return original;
            Object value = type.getMethod("getSupportedLanguage", String.class).invoke(retriever, metadata);
            if (!(value instanceof List)) return original;
            Set<String> supported = new HashSet<>();
            for (Object item : (List<?>) value) if (item instanceof String)
                supported.add(ConversationLanguagePolicy.normalize((String) item));
            if (supported.isEmpty() || supported.contains(original)) return original;
            final Method identify = odi.getClass().getMethod("identifyLanguage", String.class, String.class);
            final long deadline = started + 2000;
            String result = ConversationLanguagePolicy.recheck(messages, original, supported,
                    new ConversationLanguagePolicy.Detector() {
                        public String detect(String text) throws Exception {
                            if (SystemClock.elapsedRealtime() >= deadline) throw new IllegalStateException("deadline");
                            String code = (String) identify.invoke(odi, text, "<neutral>");
                            if (SystemClock.elapsedRealtime() >= deadline) throw new IllegalStateException("deadline");
                            return code;
                        }
                    });
            Log.i("RezossReplyLanguage", "original=" + original + " selected=" + result
                    + " turns=" + Math.min(messages.size(), 4) + " ageMs=" + (SystemClock.elapsedRealtime() - started));
            return result;
        } catch (Exception failure) {
            Log.w("RezossReplyLanguage", "Recheck retained original=" + original
                    + " reason=" + failure.getClass().getSimpleName());
            return original;
        }
    }
}
