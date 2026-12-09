// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 ssch71
package com.samsung.android.offline.languagemodel.rezoss;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Fits long summary inputs into the 384-token prompt of ss_llm_1b.
 *
 * Call transcripts easily exceed max_prompt_size, and Language Core 2.0.00.4
 * then answers "Input is too long" (1026). Called from OndevicePack.inference
 * right before the token-count check: for "summarize" requests it drops
 * repeated transcript lines (call recordings often carry every utterance twice,
 * once per side) and then removes lines from the middle, keeping the start and
 * the end of the conversation, until the prompt fits. Everything goes through
 * reflection so this builds without the app's classes.
 */
public final class PromptFit {
    private static final String IN = "[{<(Input)>}]\n";
    private static final String OUT = "\n\n[{<(Summary)>}]";
    private static final int MARGIN = 6;

    private PromptFit() {}

    public static void fit(Object pack, Object policy, Object request) {
        try {
            Object type = call(request, "getType");
            if (type == null || !"summarize".equals(type.toString())) return;
            String prompt = (String) call(policy, "getPrompt");
            if (prompt == null) return;
            int a = prompt.indexOf(IN), b = prompt.indexOf(OUT);
            if (a < 0 || b < a) return;
            Object engine = call(pack, "getModelEngine");
            Object params = call(pack, "getParameterManager");
            int max = Math.min(384, ((Number) call(params, "getMaxToken", type)).intValue()) - MARGIN;
            String head = prompt.substring(0, a + IN.length()), tail = prompt.substring(b);
            List<String> lines = dedupe(prompt.substring(a + IN.length(), b).split("\n"));
            String out = head + join(lines) + tail;
            int count = tokens(engine, out);
            for (int guard = 0; count > max && guard < 200; guard++) {
                if (lines.size() > 2) {
                    int per = Math.max(1, (count - (tokens(engine, head + tail))) / lines.size());
                    int drop = Math.min(lines.size() - 2, Math.max(1, (count - max + per - 1) / per));
                    int from = (lines.size() - drop) / 2;
                    List<String> next = new ArrayList<String>(lines.subList(0, from));
                    next.addAll(lines.subList(from + drop, lines.size()));
                    lines = next;
                } else {
                    String s = join(lines);
                    int cut = Math.max(1, s.length() * (count - max) / Math.max(1, count) + 4);
                    if (s.length() <= cut) { lines = new ArrayList<String>(); }
                    else { lines = new ArrayList<String>(); lines.add(s.substring(0, s.length() - cut)); }
                }
                out = head + join(lines) + tail;
                count = tokens(engine, out);
            }
            call(policy, "setPrompt", out);
        } catch (Throwable t) {
            // Leave the request untouched; the stock length check still applies.
        }
    }

    static List<String> dedupe(String[] src) {
        List<String> kept = new ArrayList<String>();
        String prev = null;
        for (String line : src) {
            String n = norm(line);
            if (n.isEmpty()) continue;
            if (prev != null && (n.equals(prev) || similar(n, prev))) continue;
            kept.add(line.trim());
            prev = n;
        }
        return kept;
    }

    private static String norm(String line) {
        int c = line.indexOf(" : ");
        String s = c >= 0 && c < 12 ? line.substring(c + 3) : line;
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (Character.isLetterOrDigit(ch)) b.append(Character.toLowerCase(ch));
        }
        return b.toString();
    }

    private static boolean similar(String x, String y) {
        if (x.length() < 4 || y.length() < 4) return false;
        Set<String> gx = grams(x), gy = grams(y);
        int inter = 0;
        for (String g : gx) if (gy.contains(g)) inter++;
        int union = gx.size() + gy.size() - inter;
        return union > 0 && inter * 10 >= union * 7;
    }

    private static Set<String> grams(String s) {
        Set<String> g = new HashSet<String>();
        for (int i = 0; i + 2 <= s.length(); i++) g.add(s.substring(i, i + 2));
        return g;
    }

    private static String join(List<String> lines) {
        StringBuilder b = new StringBuilder();
        for (String l : lines) { if (b.length() > 0) b.append('\n'); b.append(l); }
        return b.toString();
    }

    private static int tokens(Object engine, String s) throws Exception {
        return ((Number) call(engine, "getTokenCount", s)).intValue();
    }

    private static Object call(Object o, String name, Object... args) throws Exception {
        for (Method m : o.getClass().getMethods()) {
            if (!m.getName().equals(name) || m.getParameterTypes().length != args.length) continue;
            return m.invoke(o, args);
        }
        throw new NoSuchMethodException(name);
    }

    /**
     * Call Assistant and Voice Recorder only accept call summaries laid out as
     * "Keywords: a, b" and "Summary: ..." lines (otherwise "no keywords" /
     * summary failed). The summary LoRA writes that layout; when the model
     * still answers with plain text, rebuild the layout here. Called first in
     * PostProcessManager.runPostProcess; only prompts that ask for the two
     * keywords (summarization.call) are touched. A repeated answer is cut off.
     */
    public static String fixSummary(String out, Object request, Object policy) {
        try {
            if (out == null) return null;
            Object type = call(request, "getType");
            if (type == null || !"summarize".equals(type.toString())) return out;
            String prompt = (String) call(policy, "getPrompt");
            if (prompt == null || !(prompt.contains("키워드 2개") || prompt.contains("2 keywords"))) return out;
            String t = out.trim();
            // a second "Keywords:" means the model started over; keep the first answer
            int k = t.indexOf("Keywords:"), again = k < 0 ? -1 : t.indexOf("Keywords:", k + 1);
            if (again > 0) t = t.substring(0, again).trim();
            if (t.contains("Keywords:") && t.contains("Summary:")) return t.replaceAll("\\n{2,}", "\n");
            String body = t.replace("Keywords:", "").replace("Summary:", "").trim();
            if (body.length() == 0) return out;
            List<String> kw = new ArrayList<String>();
            for (String w : body.split("[^\\p{L}\\p{N}]+")) {
                w = stripParticle(w);
                if (w.length() >= 2 && !kw.contains(w)) kw.add(w);
                if (kw.size() == 2) break;
            }
            if (kw.isEmpty()) return out;
            if (kw.size() == 1) kw.add(kw.get(0));
            return "Keywords: " + kw.get(0) + ", " + kw.get(1) + "\nSummary: " + body;
        } catch (Throwable e) {
            return out;
        }
    }

    private static final String[] PARTICLES = {"에서", "으로", "은", "는", "이", "가",
            "을", "를", "에", "로", "과", "와", "의", "도"};

    private static String stripParticle(String w) {
        for (String p : PARTICLES)
            if (w.endsWith(p) && w.length() > p.length()) return w.substring(0, w.length() - p.length());
        return w;
    }
}
