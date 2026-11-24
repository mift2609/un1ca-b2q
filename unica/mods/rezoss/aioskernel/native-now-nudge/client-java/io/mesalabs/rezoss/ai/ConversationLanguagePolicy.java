package io.mesalabs.rezoss.ai;

import java.util.*;

/** Conservative, bounded recheck; never aliases one language to another. */
public final class ConversationLanguagePolicy {
    public interface Detector { String detect(String text) throws Exception; }
    public static String normalize(String code) {
        if (code == null) return "";
        code = code.toLowerCase(Locale.ROOT).replace('_', '-');
        if (code.equals("<neutral>")) return "";
        if (code.startsWith("fil")) return "fil";
        if (code.startsWith("hi-latn")) return "hi-latn";
        return code.length() >= 2 ? code.substring(0, 2) : "";
    }
    public static String recheck(List<String> messages, String original,
            Set<String> supported, Detector detector) throws Exception {
        if (original == null || supported.contains(original) || messages == null
                || messages.size() < 3) return original;
        int end = messages.size() - 1;
        String latest = messages.get(end);
        if (latest == null || latest.trim().isEmpty() || latest.length() > 64) return original;
        String candidate = null;
        List<String> context = new ArrayList<>();
        // Inspect at most three previous turns, with at most two detector calls.
        for (int i = end - 1; i >= Math.max(0, end - 3) && context.size() < 2; i--) {
            String text = messages.get(i);
            if (text == null || text.length() > 256) return original;
            int letters = 0;
            for (int n = 0; n < text.length(); n++) if (Character.isLetter(text.charAt(n))) letters++;
            if (letters < 24) continue;
            String language = normalize(detector.detect(text));
            if (!supported.contains(language)) return original;
            if (candidate != null && !candidate.equals(language)) return original;
            candidate = language;
            context.add(text);
        }
        if (context.size() != 2) return original;
        String joined = context.get(1) + "\n" + context.get(0) + "\n" + latest;
        return candidate.equals(normalize(detector.detect(joined))) ? candidate : original;
    }
}
