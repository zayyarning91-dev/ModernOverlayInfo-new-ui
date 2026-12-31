package com.modern.overlayinfo.newui;

import java.text.BreakIterator;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Timed word-boundary chunking for long lyric lines (pure). */
final class LyricChunking {
    private LyricChunking() {}

    static List<String> chunks(String text, int maxChars) {
        List<String> out = new ArrayList<>();
        if (text == null) { out.add(""); return out; }
        String t = text.trim();
        int max = Math.max(4, maxChars);
        if (t.length() <= max) { out.add(t); return out; }
        List<String> units = units(t);
        // Estimate chunk count, then balance target length so the
        // last chunk is not a tiny orphan.
        int count = Math.max(2, (int) Math.ceil((double) t.length() / max));
        int target = (int) Math.ceil((double) t.length() / count);
        StringBuilder cur = new StringBuilder();
        for (int i = 0; i < units.size(); i++) {
            String u = units.get(i);
            int add = u.length() + (cur.length() > 0 && needsSpace(cur, u) ? 1 : 0);
            boolean last = i == units.size() - 1;
            if (cur.length() > 0 && cur.length() + add > max
                    && (cur.length() >= target * 0.6 || !last)) {
                // Only break early if remaining can still fit in
                // remaining chunks roughly; simple greedy with max cap
                // plus balance target check below.
                if (cur.length() + add > max) {
                    out.add(cur.toString().trim());
                    cur.setLength(0);
                }
            }
            if (cur.length() > 0 && needsSpace(cur, u)) cur.append(' ');
            cur.append(u);
            // Balanced break: reached target and more remains, and
            // breaking now won't strand a tiny tail.
            if (i < units.size() - 1 && cur.length() >= target) {
                int remaining = remainingLen(units, i + 1);
                if (remaining >= Math.max(4, target / 3)) {
                    out.add(cur.toString().trim());
                    cur.setLength(0);
                }
            }
        }
        if (cur.length() > 0) out.add(cur.toString().trim());
        if (out.isEmpty()) out.add(t);
        // Merge a tiny orphan tail into previous if it fits-ish.
        if (out.size() > 1) {
            String tail = out.get(out.size() - 1);
            String prev = out.get(out.size() - 2);
            if (tail.length() <= Math.max(3, max / 5)
                    && prev.length() + 1 + tail.length() <= max + max / 3) {
                out.set(out.size() - 2, prev + " " + tail);
                out.remove(out.size() - 1);
            }
        }
        return out;
    }

    private static int remainingLen(List<String> units, int from) {
        int n = 0;
        for (int i = from; i < units.size(); i++) n += units.get(i).length() + 1;
        return n;
    }
    private static boolean needsSpace(CharSequence cur, String u) {
        if (cur.length() == 0 || u.isEmpty()) return false;
        char a = cur.charAt(cur.length() - 1), b = u.charAt(0);
        return a != ' ' && b != ' ' && !isCjk(a) && !isCjk(b);
    }
    private static boolean isCjk(char c) {
        return (c >= 0x3040 && c <= 0x30FF) || (c >= 0x3400 && c <= 0x9FFF)
                || (c >= 0xAC00 && c <= 0xD7AF) || (c >= 0x1000 && c <= 0x109F);
    }
    /** Words when spaces exist; grapheme clusters otherwise. */
    private static List<String> units(String t) {
        List<String> out = new ArrayList<>();
        if (t.contains(" ")) {
            for (String w : t.split("\\s+")) if (!w.isEmpty()) out.add(w);
            return out;
        }
        BreakIterator it = BreakIterator.getCharacterInstance(Locale.ROOT);
        it.setText(t);
        int s = it.first();
        for (int e = it.next(); e != BreakIterator.DONE; s = e, e = it.next())
            out.add(t.substring(s, e));
        if (out.isEmpty()) out.add(t);
        return out;
    }

    static String chunkAt(String text, int maxChars, double progress) {
        List<String> c = chunks(text, maxChars);
        if (c.size() == 1) return c.get(0);
        double p = Double.isNaN(progress) ? 0
                : Math.max(0, Math.min(0.999999, progress));
        // Weighted by chunk length.
        int total = 0;
        for (String s : c) total += Math.max(1, s.length());
        double at = p * total, acc = 0;
        for (String s : c) {
            acc += Math.max(1, s.length());
            if (at < acc) return s;
        }
        return c.get(c.size() - 1);
    }

    static boolean translationRowVisible(boolean enabled, String trans) {
        return enabled && trans != null && !trans.trim().isEmpty();
    }
    /** Approx chars fitting slot: ~7dp/char at 100% text size. */
    static int maxCharsForSlot(int widthDp, int textSizePct) {
        int pct = Math.max(40, Math.min(200, textSizePct));
        int n = Math.round(widthDp / 7f * 100f / pct);
        return Math.max(10, Math.min(90, n));
    }
}
